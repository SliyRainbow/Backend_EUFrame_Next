package com.eypasoft.euframe.bootstrap;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.system.service.SysConfigService;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.util.HtmlUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 零代码首次建站初始化服务。
 *
 * <p>当全新部署的数据库尚不存在活跃超级管理员（{@code role = 'ADMIN' AND status = 1}）时，
 * 允许通过 {@code /setup} 安装向导或启动环境变量一次性原子初始化首个超级管理员账号、
 * 基础站点品牌配置、默认互动策略以及「关于我们 / 隐私政策 / 用户协议」三篇基础文档。</p>
 */
@Service
public class SiteBootstrapService {

    private static final Logger LOG = LoggerFactory.getLogger(SiteBootstrapService.class);
    private static final long BOOTSTRAP_ADVISORY_LOCK_KEY = 794102831192045109L;
    private static final Pattern USERNAME_CHARS = Pattern.compile("^[A-Za-z0-9_\\-]+$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+$");

    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final IdentityAccountPersistencePort accounts;
    private final PasswordEncoder passwordEncoder;
    private final UserWalletService wallets;
    private final UserGrowthUseCase growth;
    private final SysConfigService sysConfigService;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Environment environment;

    public SiteBootstrapService(
            JdbcTemplate jdbc,
            TransactionOperations transactions,
            IdentityAccountPersistencePort accounts,
            PasswordEncoder passwordEncoder,
            UserWalletService wallets,
            UserGrowthUseCase growth,
            SysConfigService sysConfigService,
            RuntimeSettingsProvider runtimeSettings,
            Environment environment
    ) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.wallets = wallets;
        this.growth = growth;
        this.sysConfigService = sysConfigService;
        this.runtimeSettings = runtimeSettings;
        this.environment = environment;
    }

    /** 查询站点是否已完成首次安装。安装完成状态不会随管理员停用而回退。 */
    public BootstrapStatus status() {
        int usernameMin = Math.max(3, Math.min(20, runtimeSettings.usernameMinLength()));
        int passwordMin = Math.max(6, Math.min(32, runtimeSettings.passwordMinLength()));
        return new BootstrapStatus(isInitialized(), runtimeSettings.siteName(), usernameMin, passwordMin);
    }

    /**
     * 原子执行首次站点初始化。完成标记写入后永久拒绝重复初始化（HTTP 409）。
     */
    public BootstrapResult initialize(BootstrapCommand command) {
        if (command == null) {
            throw new BusinessException(400, "system.bootstrap_invalid", "初始化参数不能为空");
        }
        String siteName = normalizeRequired(command.siteName(), 80, "站点名称");
        String siteUrl = command.siteUrl() == null ? "" : command.siteUrl().strip();
        String slogan = normalizeOptional(command.slogan(), 200, "站点副标题");
        String username = validateUsername(command.username());
        String email = validateEmail(command.email());
        String nickname = normalizeOptional(command.nickname(), 30, "管理员昵称");
        validatePassword(command.password(), username);

        String encodedPassword = passwordEncoder.encode(command.password());

        return transactions.execute(tx -> {
            jdbc.execute("SELECT pg_advisory_xact_lock(" + BOOTSTRAP_ADVISORY_LOCK_KEY + ")");
            if (isInitialized()) {
                throw new BusinessException(409, "system.already_initialized", "站点已完成初始化，无法重复创建初始超级管理员");
            }
            if (accounts.existsByUsername(username)) {
                throw new BusinessException(409, "auth.username_taken", "用户名已存在，请换一个试试");
            }
            if (accounts.existsByEmail(email)) {
                throw new BusinessException(409, "auth.email_taken", "该邮箱已被占用");
            }

            IdentityAccount admin = new IdentityAccount();
            admin.setUsername(username);
            admin.setEmail(email);
            admin.setNickname(nickname.isEmpty() ? siteName + "管理员" : nickname);
            admin.setPassword(encodedPassword);
            admin.setRole("ADMIN");
            admin.setStatus(1);

            IdentityAccount saved;
            try {
                saved = accounts.save(admin);
            } catch (DataIntegrityViolationException duplicate) {
                throw new BusinessException(409, "auth.account_conflict", "用户名或邮箱已被占用");
            }

            wallets.initializeAccount(saved.getId());
            growth.initializeAccount(saved.getId());
            jdbc.update("""
                    UPDATE system.installation_state
                    SET initialized_at = COALESCE(initialized_at, CURRENT_TIMESTAMP), initialized_by = COALESCE(initialized_by, ?)
                    WHERE id = TRUE
                    """, saved.getId());

            Map<String, Object> siteBasic = new LinkedHashMap<>();
            siteBasic.put("siteName", siteName);
            siteBasic.put("siteUrl", siteUrl);
            siteBasic.put("slogan", slogan);
            sysConfigService.saveConfig("site_basic", "网站基础设置", siteBasic, "站点名称、访问域名与基础品牌信息");

            if (sysConfigService.getConfig("content_policy").isEmpty()) {
                Map<String, Object> contentDefaults = new LinkedHashMap<>();
                contentDefaults.put("allowComments", true);
                contentDefaults.put("commentRequireReview", false);
                contentDefaults.put("allowDanmaku", true);
                contentDefaults.put("requireReviewBeforePublish", true);
                sysConfigService.saveConfig("content_policy", "内容与互动策略", contentDefaults, "作品审核、评论与弹幕默认治理策略");
            }

            seedFoundationalDocumentsIfAbsent(saved.getId(), siteName);
            LOG.info("已完成站点首次初始化：siteName={}, adminId={}, username={}", siteName, saved.getId(), username);
            return new BootstrapResult(saved.getId(), saved.getUsername(), siteName);
        });
    }

    /**
     * 容器化无头部署支持：当配置了 {@code EUFRAME_BOOTSTRAP_ADMIN_*} 环境变量且当前尚无超级管理员时自动完成初始化。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void bootstrapFromEnvironmentIfConfigured() {
        String username = environment.getProperty("EUFRAME_BOOTSTRAP_ADMIN_USERNAME", "").strip();
        String email = environment.getProperty("EUFRAME_BOOTSTRAP_ADMIN_EMAIL", "").strip();
        String password = environment.getProperty("EUFRAME_BOOTSTRAP_ADMIN_PASSWORD", "");
        if (username.isEmpty() || email.isEmpty() || password.isEmpty()) {
            return;
        }
        if (isInitialized()) {
            return;
        }
        String siteName = environment.getProperty("EUFRAME_BOOTSTRAP_SITE_NAME", runtimeSettings.siteName()).strip();
        String siteUrl = environment.getProperty("EUFRAME_BOOTSTRAP_SITE_URL", runtimeSettings.siteUrl()).strip();
        String slogan = environment.getProperty("EUFRAME_BOOTSTRAP_SITE_SLOGAN", "").strip();
        String nickname = environment.getProperty("EUFRAME_BOOTSTRAP_ADMIN_NICKNAME", "").strip();
        try {
            initialize(new BootstrapCommand(
                    siteName.isEmpty() ? "EUFrame" : siteName,
                    siteUrl,
                    slogan,
                    username,
                    email,
                    nickname,
                    password
            ));
        } catch (BusinessException ex) {
            if (!"system.already_initialized".equals(ex.getMessageKey())) {
                LOG.warn("环境变量自动初始化超级管理员未生效: {}", ex.getMessage());
            }
        }
    }

    private boolean hasActiveAdmin() {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM identity.user_account WHERE role = 'ADMIN' AND status = 1)",
                Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    private boolean isInitialized() {
        Boolean initialized = jdbc.queryForObject(
                "SELECT initialized_at IS NOT NULL FROM system.installation_state WHERE id = TRUE",
                Boolean.class);
        return Boolean.TRUE.equals(initialized);
    }

    private void seedFoundationalDocumentsIfAbsent(long adminId, String siteName) {
        jdbc.update("""
                INSERT INTO content.document_category (slug, title, description, position)
                VALUES ('about', '关于与协议', '站点介绍、隐私保护规则与用户服务协议。', 5)
                ON CONFLICT (slug) DO NOTHING
                """);
        Long categoryId = jdbc.queryForObject(
                "SELECT id FROM content.document_category WHERE slug = 'about'",
                Long.class);
        if (categoryId == null) {
            return;
        }

        String safeSiteName = HtmlUtils.htmlEscape(siteName);
        List<SeedDocument> seeds = List.of(
                new SeedDocument(
                        "about",
                        "/docs/about-us",
                        "关于我们",
                        "了解 " + siteName + " 的定位、内容创作方向与联系管理员的方式。",
                        0,
                        "<p>欢迎来到 <strong>" + safeSiteName + "</strong>。本站是基于 EUFrame NEXT 构建的内容创作与互动社区平台，"
                                + "支持视频、音乐、图集、文学、游戏等多形态作品沉淀与社区交流。</p>"
                                + "<h2>参与创作与反馈</h2>"
                                + "<p>站长可在管理后台「内容与社区 → 用户文档」中随时在线编辑本页面正文，补充站点愿景、运营团队介绍与联系方式。</p>"
                ),
                new SeedDocument(
                        "privacy",
                        "/docs/privacy-policy",
                        "隐私政策",
                        "说明 " + siteName + " 如何收集、存储和保护账号资料、浏览记录与交易信息。",
                        1,
                        "<p><strong>" + safeSiteName + "</strong> 重视每一位用户的个人信息与隐私保护。本页面说明你在注册登录、浏览互动、投稿创作时的隐私权益。</p>"
                                + "<h2>一、必要信息收集与安全存储</h2>"
                                + "<ul>"
                                + "<li>账号密码全程采用高强度单向加盐哈希存储，会话通过 <code>HttpOnly</code> 安全 Cookie 维护。</li>"
                                + "<li>个人访问令牌与第三方授权刷新令牌仅存储单向摘要，工作人员无法读取明文凭证。</li>"
                                + "</ul>"
                                + "<h2>二、你的隐私控制权</h2>"
                                + "<p>你可随时前往 <a href=\"/account/privacy\">个人中心 → 隐私设置</a> 管理主页公开范围、私信接收策略与浏览历史记录。"
                                + "站长可在管理后台「用户文档」中结合实际业务补充完整隐私条款。</p>"
                ),
                new SeedDocument(
                        "terms",
                        "/docs/user-agreement",
                        "用户协议",
                        "注册并使用 " + siteName + " 各项内容浏览、创作投稿与互动服务时需遵守的约定。",
                        2,
                        "<p>欢迎使用 <strong>" + safeSiteName + "</strong>。注册账号或使用本站服务即表示你同意遵守本协议及适用法律法规。</p>"
                                + "<h2>一、账号使用规范</h2>"
                                + "<p>请妥善保管个人账号凭证，不得利用本站从事违法违规、侵权盗版、恶意刷量或破坏社区秩序的行为。</p>"
                                + "<h2>二、知识产权与内容治理</h2>"
                                + "<p>原创作品著作权归原作者所有；转载或整理内容须依法保留原作者署名与授权来源。"
                                + "站长可在管理后台「用户文档」中根据站点运营要求修订完善本协议正文。</p>"
                )
        );

        for (SeedDocument doc : seeds) {
            String searchText = doc.title() + "\n" + doc.summary() + "\n" + siteName;
            jdbc.update("""
                    INSERT INTO content.document (
                        category_id, slug, title, summary, body_html, search_text,
                        status, position, created_by, updated_by, published_at
                    ) VALUES (?, ?, ?, ?, ?, ?, 'PUBLISHED', ?, ?, ?, CURRENT_TIMESTAMP)
                    ON CONFLICT (slug) DO NOTHING
                    """,
                    categoryId, doc.slug(), doc.title(), doc.summary(), doc.bodyHtml(), searchText,
                    doc.position(), adminId, adminId);

            List<Long> docIds = jdbc.queryForList(
                    "SELECT id FROM content.document WHERE slug = ?", Long.class, doc.slug());
            if (!docIds.isEmpty() && docIds.getFirst() != null) {
                jdbc.update("""
                        INSERT INTO content.document_route (path, document_id)
                        VALUES (?, ?)
                        ON CONFLICT (path) DO NOTHING
                        """, doc.legacyRoute(), docIds.getFirst());
            }
        }
    }

    private String validateUsername(String raw) {
        int minLen = Math.max(3, Math.min(20, runtimeSettings.usernameMinLength()));
        if (raw == null || raw.isBlank()) {
            throw new BusinessException("请输入管理员用户名");
        }
        String trimmed = raw.strip();
        if (trimmed.length() < minLen || trimmed.length() > 20) {
            throw new BusinessException("用户名长度需在 " + minLen + "–20 个字符之间");
        }
        if (!USERNAME_CHARS.matcher(trimmed).matches()) {
            throw new BusinessException("用户名仅支持字母、数字、下划线和连字符");
        }
        return trimmed;
    }

    private static String validateEmail(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException("请输入管理员邮箱");
        }
        String trimmed = raw.strip();
        if (trimmed.length() > 120 || !EMAIL_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException("请输入格式正确的邮箱地址");
        }
        return trimmed;
    }

    private void validatePassword(String password, String username) {
        int minLength = Math.max(6, Math.min(32, runtimeSettings.passwordMinLength()));
        if (password == null || password.length() < minLength) {
            throw new BusinessException("密码至少 " + minLength + " 位");
        }
        if (password.length() > 64) {
            throw new BusinessException("密码长度不超过 64 位");
        }
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isLetter(c)) hasLetter = true;
            else if (Character.isDigit(c)) hasDigit = true;
        }
        if (!hasLetter || !hasDigit) {
            throw new BusinessException("密码必须同时包含字母和数字");
        }
        if (password.equalsIgnoreCase(username)) {
            throw new BusinessException("密码不能与用户名相同");
        }
    }

    private static String normalizeRequired(String raw, int maxLen, String label) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(label + "不能为空");
        }
        String trimmed = raw.strip();
        if (trimmed.length() > maxLen) {
            throw new BusinessException(label + "不能超过 " + maxLen + " 个字符");
        }
        return trimmed;
    }

    private static String normalizeOptional(String raw, int maxLen, String label) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.strip();
        if (trimmed.length() > maxLen) {
            throw new BusinessException(label + "不能超过 " + maxLen + " 个字符");
        }
        return trimmed;
    }

    private record SeedDocument(
            String slug,
            String legacyRoute,
            String title,
            String summary,
            int position,
            String bodyHtml
    ) {
    }

    public record BootstrapStatus(
            boolean initialized,
            String siteName,
            int usernameMinLength,
            int passwordMinLength
    ) {
    }

    public record BootstrapCommand(
            String siteName,
            String siteUrl,
            String slogan,
            String username,
            String email,
            String nickname,
            String password
    ) {
    }

    public record BootstrapResult(
            long adminUserId,
            String username,
            String siteName
    ) {
    }
}
