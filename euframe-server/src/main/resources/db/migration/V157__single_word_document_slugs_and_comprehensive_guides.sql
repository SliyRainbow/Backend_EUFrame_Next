-- V157: 统一用户文档单节短词地址标识（去除连字符拼接）、注册历史路径 301 永久重定向别名，
-- 并全面重写基础使用、投稿排版、社区论坛指南，新增个性化主题装扮、周边商城购物售后与商户工作台文档。

-- 1. 整理分类目录：统一单节英文标识，新增「商城与商户」分类，并优化各分类排序与说明
UPDATE content.document_category
SET slug = 'start',
    title = '开始使用',
    description = '账号注册登录、五大分区导览、搜索查找、个人中心与主题装扮。',
    position = 0,
    updated_at = CURRENT_TIMESTAMP
WHERE slug = 'getting-started'
  AND NOT EXISTS (SELECT 1 FROM content.document_category WHERE slug = 'start');

UPDATE content.document_category
SET description = '账号注册登录、五大分区导览、搜索查找、个人中心与主题装扮。',
    position = 0,
    updated_at = CURRENT_TIMESTAMP
WHERE slug = 'start';

UPDATE content.document_category
SET description = '五大分区投稿要求、电子书自动分章导入、正文排版工具与素材库管理。',
    position = 1,
    updated_at = CURRENT_TIMESTAMP
WHERE slug = 'creation';

UPDATE content.document_category
SET description = '论坛版块导航、问答与投票帖、发帖排版、版主自治与交流准则。',
    position = 2,
    updated_at = CURRENT_TIMESTAMP
WHERE slug = 'community';

INSERT INTO content.document_category (slug, title, description, position)
VALUES ('commerce', '商城与商户', '周边商城选购、订单与售后保障、商户入驻开店及店铺日常履约。', 3)
ON CONFLICT (slug) DO UPDATE
SET title = EXCLUDED.title,
    description = EXCLUDED.description,
    position = EXCLUDED.position,
    updated_at = CURRENT_TIMESTAMP;

UPDATE content.document_category
SET description = '开放 API 标准契约、个人令牌与 OAuth 2.0 授权接入、业务调用指引与在线接口目录。',
    position = 4,
    updated_at = CURRENT_TIMESTAMP
WHERE slug = 'developers';

UPDATE content.document_category
SET description = '认识马国记忆项目愿景、隐私保护规则与用户服务协议。',
    position = 5,
    updated_at = CURRENT_TIMESTAMP
WHERE slug = 'about';

-- 2. 为既有带连字符地址的文档原地切换为简洁单词标识，并在 document_route 中登记旧路径以提供 301 重定向
DO $$
DECLARE
    mapping RECORD;
    target_doc_id BIGINT;
BEGIN
    FOR mapping IN
        SELECT *
        FROM (VALUES
            ('site-navigation',         'navigation'),
            ('profile-and-account',     'profile'),
            ('submission-guide',        'publishing'),
            ('submission-template',     'formatting'),
            ('forum-editor',            'posting'),
            ('community-rules',         'rules'),
            ('privacy-policy',          'privacy'),
            ('user-agreement',          'terms'),
            ('open-api-overview',       'openapi'),
            ('open-api-authentication', 'oauth'),
            ('open-api-capabilities',   'integrations')
        ) AS t(old_slug, new_slug)
    LOOP
        SELECT id INTO target_doc_id FROM content.document WHERE slug = mapping.old_slug;
        IF target_doc_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM content.document WHERE slug = mapping.new_slug) THEN
            UPDATE content.document
            SET slug = mapping.new_slug,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = target_doc_id;
        ELSE
            SELECT id INTO target_doc_id FROM content.document WHERE slug = mapping.new_slug;
        END IF;

        IF target_doc_id IS NOT NULL THEN
            INSERT INTO content.document_route (path, document_id)
            VALUES ('/docs/' || mapping.old_slug, target_doc_id)
            ON CONFLICT (path) DO UPDATE SET document_id = EXCLUDED.document_id;
        END IF;
    END LOOP;
END $$;

-- 3. 同步更新「关于我们」「隐私政策」「用户协议」正文中引用的旧版内部文档链接，保留原有正文条款不变
UPDATE content.document
SET body_html = REPLACE(
        REPLACE(
            REPLACE(
                REPLACE(body_html,
                    '/docs/privacy-policy', '/docs/privacy'),
                '/docs/user-agreement', '/docs/terms'),
            '/docs/submission-guide', '/docs/publishing'),
        '/docs/community-rules', '/docs/rules'),
    updated_at = CURRENT_TIMESTAMP
WHERE slug IN ('about', 'privacy', 'terms')
  AND (
      body_html LIKE '%/docs/privacy-policy%'
      OR body_html LIKE '%/docs/user-agreement%'
      OR body_html LIKE '%/docs/submission-guide%'
      OR body_html LIKE '%/docs/community-rules%'
  );

-- 4. 若全新初始化环境尚未写入「关于我们」「隐私政策」「用户协议」，按幂等兜底补齐基础页面以保障侧栏底栏链接可用
WITH author_candidate AS (
    SELECT COALESCE(
        (SELECT d.created_by
         FROM content.document d
         JOIN identity.user_account u ON u.id = d.created_by
         WHERE u.status = 1
         ORDER BY d.id
         LIMIT 1),
        (SELECT u.id
         FROM identity.user_account u
         WHERE u.role = 'ADMIN' AND u.status = 1
         ORDER BY u.id
         LIMIT 1)
    ) AS author_id
),
about_category AS (
    SELECT id AS category_id FROM content.document_category WHERE slug = 'about'
),
legal_fallback(slug, title, summary, position, body_html, search_text) AS (
    VALUES
    (
        'about',
        '关于我们',
        '认识马国记忆、项目愿景与社区参与方式，了解如何联系管理员。',
        0,
        $about$<p>马国记忆（EYPA）是面向《小马宝莉》爱好者的同人作品整理与社区交流平台，由 EYPA 团队与社区成员共同维护。我们希望让散落在各处的优秀同人作品更容易被检索与阅读，也让作品背后的创作脉络与文化记忆得到妥善保存。</p>
<blockquote data-tone="purple"><p>方向决定道路，道路决定命运；马迷创造历史，平凡成就伟大。</p></blockquote>
<h2>一、项目初衷</h2>
<p>同人圈的生命力不仅来自作品本身，也来自创作者、译者、考据整理者与读者之间的长久陪伴。随着外部网盘失效、旧平台关停与个人主页变迁，许多珍贵的早期同人影像、音乐、文稿与汉化游戏正逐渐难以寻觅。</p>
<p>马国记忆致力于在尊重原作者署名与授权意愿的前提下，系统整理并留存视频、音乐、图集、文学与游戏作品，方便同好翻阅鉴赏，也为新入圈的朋友留下一份清晰的文化索引。</p>
<h2>二、参与和联系</h2>
<p>欢迎每一位创作者与整理者通过 <a href="/docs/publishing">作品投稿指南</a> 分享作品或补充资料，也欢迎在遵守 <a href="/docs/rules">社区交流准则</a> 的前提下参与论坛讨论。如遇版权署名的订正诉求、账号异常或站点建议，可通过站内 <a href="/messages">私信</a> 或论坛反馈版块联系管理团队。</p>$about$,
        '关于我们 马国记忆 EYPA 项目愿景 同人整理 联系管理员'
    ),
    (
        'privacy',
        '隐私政策',
        '说明马国记忆如何收集、使用、存储和保护你的账号资料与浏览数据。',
        1,
        $privacy$<p>马国记忆重视每一位社区成员的个人信息与隐私保护。本政策说明你在注册登录、浏览互动、投稿创作及使用周边商城时，站点会处理哪些必要数据以及你享有的控制权。</p>
<h2>一、我们收集的必要信息</h2>
<ul>
<li><strong>账号与认证信息：</strong>注册时填写的用户名、电子邮箱、加密存储的密码摘要，以及你主动绑定的第三方登录标识（如 QQ 互联 OpenID）。</li>
<li><strong>公开资料与创作内容：</strong>你在 <a href="/account/profile">个人资料</a> 中主动填写的昵称、头像、简介，以及公开发布的作品、评论与论坛帖子。</li>
<li><strong>浏览记录与推荐偏好：</strong>用于跨设备同步阅读进度的 <a href="/account/history">浏览历史</a> 与 <a href="/account/recommendation">推荐偏好</a>；你可随时在设置中关闭记录或清空历史。</li>
<li><strong>商城履约信息：</strong>仅在你购买实物周边或申请商户结算时，才会收集并加密传输收货人地址、订单流水与提现收款信息。</li>
</ul>
<h2>二、Cookie 与安全存储</h2>
<p>官方网页使用 <code>HttpOnly</code> 会话 Cookie 维持登录态以防范脚本窃取；密码全程经高强度单向哈希加盐处理，个人访问令牌（PAT）与 OAuth 刷新令牌在服务端仅保存 SHA-256 摘要，任何工作人员均无法查看你的明文密码。</p>
<h2>三、你的隐私控制权</h2>
<p>你可以随时前往 <a href="/account/privacy">个人中心 → 隐私设置</a> 控制公开主页动态、收藏夹与关注列表的可见范围，也可以在开发者凭证页随时吊销已授权的第三方应用。</p>$privacy$,
        '隐私政策 个人信息 Cookie 浏览历史 推荐偏好 隐私设置'
    ),
    (
        'terms',
        '用户协议',
        '使用马国记忆各项社区服务、内容投稿与交易功能时需共同遵守的约定。',
        2,
        $terms$<p>欢迎来到马国记忆（EYPA）。注册账号或使用本站提供的内容浏览、投稿创作、论坛讨论、周边商城及开放接口服务，即表示你同意遵守本协议及站内相关规范。</p>
<h2>一、账号使用与保管</h2>
<p>你应当使用本人可正常接收邮件的真实邮箱注册，并妥善保管密码、邮箱验证码与个人访问令牌。账号仅限本人使用；请勿在任何非官方网页输入本站密码，因主动外借账号或泄露凭证造成的损失需由本人承担。</p>
<h2>二、内容发布与知识产权</h2>
<ul>
<li>原创作品的著作权归原作者所有；你在本站发布原创内容，即授权本站提供在线展示、检索与按你所设权限的文件分发服务。</li>
<li>搬运、翻译或整理他人作品时，请严格遵循 <a href="/docs/publishing">作品投稿指南</a>，完整保留原作者署名、译者信息与可核实的原始出处，并尊重原作者关于转载或下架的要求。</li>
<li>站内一切发帖、评论与私信互动均须遵守法律法规及 <a href="/docs/rules">社区交流准则</a>。</li>
</ul>
<h2>三、服务变更与问题反馈</h2>
<p>为保障社区安全与运行质量，管理团队有权对违规内容或滥用接口的行为采取下架、禁言或封禁等处置措施。同时，请一并阅读 <a href="/docs/privacy">隐私政策</a> 与 <a href="/docs/about">关于我们</a>。</p>$terms$,
        '用户协议 服务条款 账号保管 著作权 转载署名'
    )
)
INSERT INTO content.document (
    category_id, slug, title, summary, body_html, search_text,
    status, position, created_by, updated_by, published_at
)
SELECT
    c.category_id,
    f.slug,
    f.title,
    f.summary,
    f.body_html,
    f.title || E'\n' || f.summary || E'\n' || f.search_text,
    'PUBLISHED',
    f.position,
    a.author_id,
    a.author_id,
    CURRENT_TIMESTAMP
FROM legal_fallback f
CROSS JOIN about_category c
CROSS JOIN author_candidate a
WHERE a.author_id IS NOT NULL
ON CONFLICT (slug) DO NOTHING;

-- 5. 全面更新与补齐 15 篇核心用户指南（采用简洁单节英文标识，消除失效旧路由，覆盖现版本完整功能）
WITH author_candidate AS (
    SELECT COALESCE(
        (SELECT d.created_by
         FROM content.document d
         JOIN identity.user_account u ON u.id = d.created_by
         WHERE u.status = 1
         ORDER BY d.id
         LIMIT 1),
        (SELECT u.id
         FROM identity.user_account u
         WHERE u.role = 'ADMIN' AND u.status = 1
         ORDER BY u.id
         LIMIT 1)
    ) AS author_id
),
guide_docs(category_slug, slug, title, summary, position, body_html, search_text) AS (
    VALUES
    -- ==================== 分类 1：start（开始使用） ====================
    (
        'start',
        'account',
        '注册、登录与账号安全',
        '通过站内弹窗快速完成邮箱注册、QQ 快捷登录或找回密码，并管理邮箱与会话安全。',
        0,
        $d_account$<p>马国记忆采用全站统一的<strong>无跳转弹窗登录</strong>设计。无论你正在阅读小说章节、浏览画廊还是停留在某个视频分集，都可以原地呼出登录窗口，登录后页面不会整页刷新，也不会丢失当前的阅读进度。</p>
<h2>一、如何呼出登录与注册窗口</h2>
<ul>
<li><strong>桌面端：</strong>点击左侧边栏最底部的「登录 / 注册」卡片即可打开认证弹窗。</li>
<li><strong>移动端：</strong>点击左上角菜单图标展开抽屉侧栏，在底部点击「登录 / 注册」；此外，当你以游客身份点击点赞、收藏、关注或签到等按钮时，系统也会自动弹出登录窗口。</li>
</ul>
<h2>二、注册新账号</h2>
<ol>
<li>在认证弹窗底部切换至「注册账号」。</li>
<li>填写便于记忆的用户名（注册后作为唯一登录标识之一）、本人长期可用的电子邮箱以及登录密码。</li>
<li>当站点开启邮箱验证时，点击「获取验证码」，前往邮箱查收 6 位数字验证码（若收件箱未见，请留意垃圾邮件箱），填入后提交即可完成注册并自动登录。</li>
</ol>
<h2>三、登录方式与 QQ 快捷登录</h2>
<ul>
<li><strong>密码登录：</strong>支持直接输入<strong>用户名</strong>或<strong>绑定邮箱</strong>配合密码登录。</li>
<li><strong>QQ 互联登录：</strong>若站点已启用 QQ 登录，点击弹窗下方的 QQ 图标即可跳转腾讯官方授权页。首次使用 QQ 登录时，系统会引导你将该 QQ 号<strong>绑定至已有站内账号</strong>，或直接创建新账号；绑定完成后，日后一键即可登入。</li>
</ul>
<h2>四、找回密码与安全维护</h2>
<p>忘记密码时，在登录弹窗点击「忘记密码？」，输入账号绑定的电子邮箱获取验证码，校验通过后即可直接设定新密码。</p>
<blockquote data-tone="yellow"><p><strong>密码变更联动保护：</strong>当你重设密码或在 <a href="/account/security">个人中心 → 账号安全</a> 中修改密码、更换绑定邮箱时，系统会自动吊销此前签发的所有旧会话与外部个人访问令牌，确保账号即使曾有凭证外泄也能立即恢复安全。</p></blockquote>$d_account$,
        '注册 登录 找回密码 忘记密码 邮箱验证码 QQ登录 绑定QQ 账号安全 修改密码 更换邮箱'
    ),
    (
        'start',
        'navigation',
        '认识网站与五大内容分区',
        '熟悉首页推荐与关注动态流、视频/音乐/图库/文学/游戏五大分区阅读器，以及侧栏和移动端操作体验。',
        1,
        $d_nav$<p>马国记忆围绕小马同人创作的五种主要载体设计了独立的浏览与阅读界面，让你在看番剧同人、听歌、翻画集、读长篇小说和找同人游戏时，都能获得贴合该媒介习惯的体验。</p>
<h2>一、首页信息流：推荐、最新与关注</h2>
<p><a href="/">首页</a> 将五大分区的新近作品与精选佳作汇聚在同一瀑布流中，顶部频道栏在向下滚动时会自动吸附在视口上方：</p>
<ul>
<li><strong>推荐：</strong>结合社区热度与你的阅读偏好推送作品。如果你对某张推荐卡片不感兴趣，可点击卡片菜单选择「不感兴趣」或减少某位作者、某个标签的推送；点击右侧<strong>「换一换」</strong>即可刷新一批新内容。</li>
<li><strong>最新：</strong>按作品发布时间倒序呈现全站刚刚过审上架的新投稿。</li>
<li><strong>关注：</strong>登录后可在此集中查看你所关注创作者的最新作品动态，不再错过熟悉的作者更新。</li>
</ul>
<h2>二、五大内容分区各自怎么逛</h2>
<ul>
<li><strong><a href="/video">视频</a>：</strong>支持多 P 分集选集、倍速与画质控制，以及与时间轴同步的<strong>弹幕发送与开关</strong>；标题下会实时显示当前同集在线观看人数。</li>
<li><strong><a href="/music">音乐</a>：</strong>提供专辑与单曲曲目单、同步滚动歌词；点击播放后，页面底部会浮出全局<strong>迷你播放条</strong>，切换去逛论坛或看文档时音乐也不会中断。</li>
<li><strong><a href="/gallery">图库</a>：</strong>针对插画、条漫与设定集优化，点击任意作品插图即可打开高清灯箱，支持键盘方向键翻页与原图缩放查看。</li>
<li><strong><a href="/literature">文学</a>：</strong>作品主页展示字数、预计阅读时长、导读简介与完整章节目录；进入单章阅读页后，可在右上角<strong>阅读设置</strong>中自由调整字号、行距、版心宽窄与护眼纸张底色，系统会自动记住你读到了哪一章，支持作品页一键「继续阅读」或导出 <code>EPUB</code> / <code>TXT</code> 离线阅读。</li>
<li><strong><a href="/games">游戏</a>：</strong>按发行版本清晰整理适用平台（Windows / Android / macOS / Linux / Web）、运行环境说明、直连资源包或外部网盘链接与提取码。</li>
</ul>
<h2>三、侧栏导航与移动端手势</h2>
<p>桌面端左侧栏支持点击顶部折叠按钮收窄为纯图标栏；<strong>「用户文档」及关于我们、隐私政策、用户协议均常驻在左侧栏底部</strong>。手机访问时，作品详情页的点赞、收藏、评论与下载操作栏停靠在屏幕底部，向下沉浸阅读时自动收起让出视野，轻轻上滑即可重新唤出。</p>$d_nav$,
        '首页 推荐 最新 关注 换一换 不感兴趣 视频 弹幕 音乐 迷你播放器 歌词 图库 灯箱 文学 阅读设置 继续阅读 EPUB 游戏 侧栏'
    ),
    (
        'start',
        'search',
        '全站搜索、分类与标签查找',
        '善用顶栏实时联想搜索、多维分类词条筛选与同义词标签召回，精准找到冷门或跨语种同人作品。',
        2,
        $d_search$<p>同人作品常常同时拥有英文原名、常见中文译名与圈内简称（例如角色昵称或企划缩写）。站内搜索与分类体系专门针对这一特点做了同义词与多维词条适配。</p>
<h2>一、顶栏实时联想与综合检索</h2>
<p>在页面顶部的搜索框输入作品标题、作者昵称或关键词时，下拉面板会即时给出匹配联想词与热搜发现；按下回车即可进入 <a href="/search">搜索结果页</a>：</p>
<ul>
<li><strong>综合视图：</strong>将匹配到的视频、音乐、文学、图集与游戏按相关度混排展示，适合只记得作品名字但不确定载体类型的场景。</li>
<li><strong>专项切换：</strong>可在搜索页顶部分别切换至具体的作品分区，或专门查找<strong>社区帖子</strong>、<strong>论坛版块</strong>与<strong>站内用户</strong>。</li>
</ul>
<h2>二、同义词与关联标签自动匹配</h2>
<p>站内搜索引擎内置了由编辑团队与算法共同维护的<strong>标签同义词库</strong>。无论是搜索中文名、英文原名还是常见简称，系统都会一并召回挂有对应标准标签的作品。在任意作品详情页底部点击一枚标签，即可查看该标签下的全部关联作品，并支持在保留该标签的同时继续叠加分区筛选。</p>
<h2>三、分区多维分类筛选</h2>
<p>如果你并没有明确的目标作品，只是想“找一部完结的长篇冒险小说”或“听几首同人摇滚纯音乐”，可以直接从左侧栏进入对应分区。每个分区顶部都提供按<strong>题材、篇幅、语种、完结状态或平台</strong>划分的多维分类目录，点击词条即可层层缩小范围，并按最新上架或近期热度排序。</p>
<blockquote data-tone="blue"><p><strong>查找站内说明与接口：</strong>顶部搜索框专门用于检索社区作品、帖子与创作者；如果你想查找网站功能说明，请直接使用 <a href="/docs">用户文档</a> 右上角的文档搜索框，或前往 <a href="/docs/reference">开放接口规范目录</a> 检索 API。</p></blockquote>$d_search$,
        '搜索 联想 热搜 标签 同义词 译名 多维分类 筛选 检索用户 搜索帖子'
    ),
    (
        'start',
        'profile',
        '个人主页、用户中心与高级通行证',
        '管理个人公开主页、隐私开关、默认收藏夹、浏览历史与推荐画像，了解高级通行证权益与下载规则。',
        3,
        $d_profile$<p>点击任意作品作者栏、评论区或论坛帖子里的用户头像，即可访问对方的<strong>公开个人主页</strong>；而你自己的资料维护、阅读足迹、资产记录与访问权限，则统一收纳在侧栏底部头像菜单进入的 <a href="/account">个人中心</a> 中。</p>
<h2>一、个人资料与隐私边界</h2>
<ul>
<li><strong><a href="/account/profile">编辑资料</a>：</strong>上传并裁剪高清头像、修改展示昵称与个人简介。</li>
<li><strong><a href="/account/privacy">隐私设置</a>：</strong>你可以自主决定是否在公开主页向他人展示自己的关注列表、粉丝列表、互动动态或收藏内容。</li>
<li><strong>收藏夹可见性：</strong>在作品页点击收藏会将作品收入你的默认收藏夹，你可以随时将收藏夹设为公开分享给同好，或设为仅自己可见。</li>
</ul>
<h2>二、浏览历史与推荐偏好管理</h2>
<ul>
<li><strong><a href="/account/history">浏览历史</a>：</strong>按日期分组记录你近期看过的视频、小说与帖子，支持单条移除、清空全部，或暂时关闭历史记录开关。</li>
<li><strong><a href="/account/recommendation">推荐偏好</a>：</strong>在这里可以集中调整你感兴趣的标签偏好，查看系统为你生成的兴趣画像解释，也可以随时恢复此前误点「不感兴趣」屏蔽掉的作品、标签或创作者。</li>
</ul>
<h2>三、高级通行证与受控资源下载</h2>
<p>站内绝大多数全年龄与青少年向作品均可直接免费阅览。仅当作品分级为受限成人级（<code>ADULT</code>）、作者设置了「有效通行证可见」隐藏段落，或部分大体积资源包配置了通行证下载门槛与频次配额时，才需要持有有效的高级通行证。</p>
<ul>
<li>前往 <a href="/account/content-pass">个人中心 → 内容权限</a> 即可查看当前通行证状态、剩余有效天数及每日资源下载额度。</li>
<li>通行证支持直接使用站内<strong>积分</strong>兑换（无须现金充值）；在有效期内再次兑换会自动在原到期时间上顺延天数，不会浪费剩余时长。</li>
<li>所有通行证兑换记录与商城实物订单统一汇总在 <a href="/account/orders">我的订单</a> 中，支持按类型筛选与展开查看成交明细。</li>
</ul>$d_profile$,
        '个人主页 用户中心 个人资料 隐私设置 收藏夹 浏览历史 推荐偏好 不感兴趣 高级通行证 内容权限 下载配额'
    ),
    (
        'start',
        'personalize',
        '签到成长、装扮衣橱与自定义主题',
        '通过每日签到获取积分与经验等级，佩戴个性头像框与头衔，或用主题编辑器定制专属配色、壁纸与侧栏快捷入口。',
        4,
        $d_personalize$<p>除了浏览与创作，你还可以通过日常互动积累成长等级与社区积分，装扮自己的评论区外观，甚至把整个网站的配色、圆角、字体与背景改成自己最喜欢的角色主题。</p>
<h2>一、每日签到、等级经验与积分</h2>
<p>登录后点击顶栏右侧的<strong>「签到」</strong>按钮即可展开签到日历浮窗完成当日打卡，也可前往 <a href="/account/growth">个人中心 → 等级与成长</a> 查看完整的连续签到日历、当前等级晋升进度与经验明细。</p>
<blockquote data-tone="teal"><p><strong>积分与钱包余额的区别：</strong><strong>站内积分</strong>通过每日签到与社区活跃免费获得，专门用于兑换 <a href="/account/decoration-shop">个性装扮</a> 与 <a href="/account/content-pass">高级通行证</a>；<strong>钱包余额</strong>（<a href="/account/wallet">我的钱包</a>）则是用于 <a href="/market">周边商城</a> 购买实物商品或查看充值退款流水的资金账户，两者彼此独立。</p></blockquote>
<h2>二、装扮商城与衣橱佩戴</h2>
<p>前往 <a href="/account/decoration-shop">装扮商城</a> 可以使用积分兑换社区限定的<strong>头像框</strong>与<strong>专属头衔徽章</strong>。兑换后进入 <a href="/account/decorations">我的装扮</a> 点击「佩戴」，你在全站文章评论区、论坛主楼与回帖中的头像与昵称旁就会实时展示所选装扮，随时可自由切换或卸下。</p>
<h2>三、自定义整站主题与布局</h2>
<p>在左下角用户菜单或 <a href="/account/theme">个人中心 → 界面主题</a> 中打开<strong>主题编辑器</strong>，所有改动都会在当前画面实时预览，且仅对你本人生效：</p>
<ul>
<li><strong>调色盘与外观：</strong>自由挑选主色（系统会自动推算协调的明暗色阶，也支持手动微调辅色与对比度）、切换界面圆角大小、正文字体（系统默认、衬线宋、楷体、圆体、等宽）以及整体字号缩放。</li>
<li><strong>整站背景与毛玻璃：</strong>支持纯色、双色渐变、八种几何/星心纹样，或直接上传自己喜欢的壁纸插画，并调节页面面板的透光度与背景虚化程度（管理后台与商户工作台会自动保持纯净实色，避免壁纸干扰表格操作）。</li>
<li><strong>个性化布局与快捷入口：</strong>可调整首页默认打开的频道、宽屏瀑布流列数（3～5 列）、顶栏快捷按钮显隐，还能在左侧栏添加最多 8 个<strong>自定义站内快捷入口</strong>（如常逛的某个论坛版块或标签页）。</li>
<li><strong>备份与分享：</strong>精心调好的主题可一键导出为 <code>euframe-theme.json</code> 文件留存备份，或导入同好分享的主题配置文件。</li>
</ul>$d_personalize$,
        '签到 连续签到 等级 经验 积分 钱包 装扮商城 头像框 头衔 自定义主题 主题编辑器 壁纸 毛玻璃 圆角 字体 快捷入口 euframe-theme.json'
    ),

    -- ==================== 分类 2：creation（创作与资源） ====================
    (
        'creation',
        'publishing',
        '作品投稿、电子书导入与素材管理',
        '详解五大品类作品投稿流程、文学 .epub/.docx/.txt/.md 自动分章导入、大文件分片上传、下载权限与无损修订审核。',
        0,
        $d_publishing$<p>点击顶栏右上角的<strong>「投稿」</strong>按钮，或从用户菜单进入 <a href="/creator">创作中心</a>，即可发布与管理你的原创、汉化或整理作品。投稿前建议先用站内搜索确认是否已有重复条目，并确保你拥有相应的发布或转载许可。</p>
<h2>一、五大作品品类的资源整理方式</h2>
<ul>
<li><strong>视频投稿：</strong>支持单集作品与多 P 连载选集。大体积视频走自动分片断点续传，上传后可拖拽调整分集顺序、单独设置分集标题与封面海报。</li>
<li><strong>音乐投稿：</strong>填写专辑/单曲信息与创作者阵容，按曲目顺序上传无损或高码率音频，并可为每首曲目配置封面与时间轴歌词。</li>
<li><strong>文学投稿与电子书一键导入：</strong>除了在编辑器中逐章新建与排版外，创作端支持直接上传 <code>.epub</code>、<code>.docx</code>、<code>.txt</code> 或 <code>.md</code>（Markdown）文稿——服务端会自动解析目录结构、批量拆分为独立章节并完成安全排版净化，省去长篇小说手动复制粘贴数十章的繁琐工作。</li>
<li><strong>图库投稿：</strong>支持多张高清插画或漫画页批量上传，拖拽即可编排阅读先后顺序，并可为单张图片补充说明文字。</li>
<li><strong>游戏投稿：</strong>支持按发行版本号（如 <code>v1.2.0 汉化版</code>）维护运行平台、更新日志、站内直传安装包，或填写外部网盘地址与提取码。</li>
</ul>
<h2>二、分级、下载权限与附加文件</h2>
<p>在编辑页下方的「资源下载设置」区域，你可以挂载作品原档、设定集或补丁附件，并为每组文件单独指定下载条件（允许直接下载、仅登录用户可下载、仅有效高级通行证可下载，或禁止下载仅在线阅览）。请通过专用权限开关控制访问范围，不要把网盘密码写在标题里。</p>
<h2>三、草稿保存与线上无损修订</h2>
<p>未写完的稿件可随时保存草稿。作品首次提交并通过审核上架后，若你后续发现错别字、需要追加新章节或更新游戏新版本，直接进入编辑页修改提交即可：</p>
<blockquote data-tone="green"><p><strong>线上无损修订机制：</strong>已发布作品提交修改后，新内容会作为「修订稿」进入审核队列；在编辑/审核员确认通过之前，<strong>读者在线上看到的依然是原本已过审的稳定版本</strong>，作品不会因为一次日常更新而暂时下架消失。你也可以随时撤回尚未过审的修订草稿。</p></blockquote>
<h2>四、个人媒体素材库</h2>
<p>你在投稿与发帖过程中上传过的所有图片、音视频与附件都会统一归档在 <a href="/creator/media">创作中心 → 媒体库</a> 中，方便跨稿件复用或重命名。为防止误删导致线上作品破损，正在被已发布作品或修订稿引用的文件会受到保护，解除引用后方可彻底删除。</p>$d_publishing$,
        '投稿 创作中心 视频多P 音乐歌词 文学导入 epub docx txt markdown 自动分章 图集 游戏版本 提取码 分片上传 下载权限 无损修订 媒体库'
    ),
    (
        'creation',
        'formatting',
        '作品说明结构与富文本排版指南',
        '如何写出清晰体面的作品导读与授权说明，以及灵活运用多色引言、折叠面板、防剧透遮罩与权限隐藏块。',
        1,
        $d_formatting$<p>一篇排版清爽、署名清晰的作品说明，既能让读者迅速判断作品合不合口味，也是对原作者与汉化协力成员最直接的尊重。你不需要套用死板的填空格式，按作品实际情况自然分段即可。</p>
<h2>一、推荐的正文组织脉络</h2>
<ol>
<li><strong>一句话导读与排雷提示：</strong>简明交代故事背景、主要出场角色、篇幅或游玩时长。若作品含有跳吓（Jumpscare）、强烈频闪画面、致郁刀子或特定CP倾向，建议在开头温和提醒。</li>
<li><strong>创作者署名与原始出处：</strong>原创作品可介绍参与协力的画师、曲师或校对；搬运与汉化作品请务必写明<strong>原作者名称、原始发布平台链接、首发日期以及译者/授权情况</strong>。拿不准的年代信息请如实注明“出处待考”，不要凭猜测编造。</li>
<li><strong>食用或运行说明：</strong>例如同人游戏的解压注意事项、按键操作、字库依赖，或系列长篇小说的推荐阅读先后顺序。</li>
</ol>
<h2>二、善用编辑器的进阶排版工具</h2>
<p>作品正文与论坛长帖共用同一套所见即所得富文本编辑器，工具栏提供了几项非常实用的排版组件：</p>
<ul>
<li><strong>多色调引言块：</strong>点击工具栏的引号图标即可插入引言，并可通过旁边的调色板按钮切换<strong>默认、紫色、蓝色、青色、绿色、黄色、红色、粉色</strong>共 8 种柔和色阶。非常适合用来摘录原作题记、高亮展示原作者授权声明，或做醒目的版本注意事项提示。</li>
<li><strong>折叠面板：</strong>适合收纳动辄上百行的历史更新日志、完整演职员名单、长篇考据注释或通关攻略，让正文首屏保持干净利落。</li>
<li><strong>防剧透遮罩（小黑条）：</strong>选中涉及核心反转或结局悬念的文字点击「防剧透」按钮，读者阅读时默认呈遮盖状态，点击或按键盘回车/空格键才会揭开。</li>
<li><strong><code>@</code> 提及用户：</strong>输入或点击 <code>@</code> 搜索站内协力伙伴的昵称，即可生成直达对方主页的胶囊名片并发送互动提醒。</li>
<li><strong>权限隐藏区块：</strong>编辑器锁形菜单支持将选定段落设为<strong>登录可见、回复后可见或有效通行证可见</strong>。与前端防剧透遮罩不同，权限隐藏区块由服务端严格鉴权，未满足条件的访客在网页源码中也无法读取其中内容。</li>
</ul>
<details><summary>展开查看：发布前的 30 秒自查清单</summary><div data-details-body=""><p>1. 封面比例是否清晰，标题是否同时兼顾了易读性与检索关键词（如保留中英双语译名）？</p><p>2. 视频分集、音乐曲目或小说章节的排列顺序是否正确，有没有遗漏空标题？</p><p>3. 附件是否已挂载到页面下方的「资源下载设置」区，而不是在正文里贴失效的站内临时地址？</p></div></details>$d_formatting$,
        '作品说明 排版指南 富文本编辑器 引言颜色 折叠面板 防剧透 小黑条 @提及 隐藏内容 回复可见 通行证可见 转载署名'
    ),

    -- ==================== 分类 3：community（社区交流） ====================
    (
        'community',
        'forum',
        '社区论坛、问答投票与版主自治',
        '玩转论坛版块关注、专题聚合、问答悬赏采纳、单多选投票、帖子评分，以及申请成为版块版主参与社区共治。',
        0,
        $d_forum$<p><a href="/community">社区讨论（论坛）</a> 是大家聊剧情设定、晒周边手作、交流创作经验、提问求助与提交站点建议的公共广场。相比作品区，论坛的互动形式更加灵活多样。</p>
<h2>一、版块导航、筛选与专题</h2>
<ul>
<li><strong>版块目录与关注：</strong>点击论坛顶部的版块切换菜单或进入 <a href="/community/boards">全部版块目录</a>，可查看各版块的定位与发帖须知。遇到常逛的版块点击「关注」，之后在论坛顶部切到「关注」标签就能只看这些版块的帖子。</li>
<li><strong>快速筛选与排序：</strong>支持一键筛选<strong>精华帖、问答帖、投票帖</strong>，并可按「最新回复」「最新发布」「热门讨论」或「高分评价」切换排序。</li>
<li><strong><code>#</code> 专题聚合：</strong>同一企划、马聚活动或系列考据的帖子可以关联到同一个<strong>专题</strong>下，点击帖子上的 <code>#专题</code> 标签即可聚合浏览该主题脉络下的全部讨论。</li>
</ul>
<h2>二、三种主题帖玩法与互动</h2>
<ol>
<li><strong>普通讨论帖：</strong>适合日常分享、同人杂谈、活动返图与深度专栏。读者除了回帖和楼中楼追评，还可以为主楼<strong>打分评价</strong>。</li>
<li><strong>问答求助帖：</strong>遇到资源寻物、软件排障或设定疑问时，发帖类型选择「问答」。热心同好在评论区给出解答后，楼主（或版主代为确认）可将最有帮助的一条根回复<strong>「采纳为最佳答案」</strong>——帖子随即标记为已解决，最佳答案也会置顶高亮，方便后来遇到同样问题的人一眼看到。</li>
<li><strong>投票帖：</strong>发帖时可附加单选或多选投票选项并设定截止时间，适合征集活动意愿或角色人气趣味票选，投票结果实时统计展示。</li>
</ol>
<h2>三、版主竞聘与社区自治</h2>
<p>马国记忆各论坛版块实行由热心社区成员共同维护的版主自治机制：</p>
<ul>
<li>如果你熟悉某个版块的交流氛围且愿意协助维护秩序，可在该版块页面提交<strong>版主竞聘申请</strong>，说明管理思路，经站点管理员审核通过后即正式就任该版块版主。</li>
<li>现任版主在自己所辖版块内拥有独立的 <a href="/community/moderation">版务工作台</a> 与帖子治理菜单，可执行辖区内待审帖审核、主题帖<strong>置顶、加精、移动版块、锁定回帖、隐藏违规帖</strong>以及在回帖区标记<strong>「精彩回复」</strong>。</li>
</ul>$d_forum$,
        '社区论坛 版块目录 关注版块 专题 问答帖 最佳答案 采纳 投票帖 帖子评分 精彩回复 版主申请 版务工作台 加精 置顶'
    ),
    (
        'community',
        'posting',
        '论坛发帖与互动排版技巧',
        '选对版块与帖子形态、关联专题标签、利用草稿与门禁区块组织长帖，让你的讨论更容易获得回应。',
        1,
        $d_posting$<p>在 <a href="/community">论坛首页</a> 使用顶部快捷发帖入口，或前往 <a href="/creator/new?type=FORUM">新建帖子</a> 完整编辑器，即可起草并发布社区话题。</p>
<h2>一、拟定好标题与选对版块</h2>
<p>发帖前请先留意目标版块的简介说明：求助寻物建议用「问答帖」并发在对应互助版块，站点 Bug 与功能建议请发往站务反馈版块并附上复现步骤与截图。清晰的标题（如《【求助】寻找一首 2018 年左右带小提琴独奏的 Luna 同人曲》）远比《求问大佬有人知道吗》更容易吸引知情同好点进来解答。</p>
<h2>二、图文穿插与权限门禁</h2>
<ul>
<li><strong>封面与插图：</strong>长篇图文帖可单独设置一张横幅封面，正文插图可直接从本地上传或从个人媒体库选取，读者点击插图即可唤出大图灯箱浏览。</li>
<li><strong>论坛专属可见门槛：</strong>除了通用的多色引言、折叠面板与防剧透黑条外，论坛帖子的隐藏内容工具支持设置<strong>登录可见、回复本帖后可见或持有有效通行证可见</strong>，方便楼主分享需要互动反馈的整理心得或限定福利。</li>
<li><strong>避免以帖代库：</strong>如果你要分享完整的汉化游戏包、多集视频或整本小说，请前往对应的 <a href="/docs/publishing">作品分区投稿</a>，以便获得专门的播放器、章节阅读器与标签索引，再在论坛发帖附上作品链接展开讨论。</li>
</ul>
<h2>三、草稿与后续补充</h2>
<p>编写长帖时可随时点击「保存草稿」，草稿保存在 <a href="/creator">创作中心</a> 的帖子列表中，改完点击发布即可正式上线。帖子发出后若需补充进展，直接编辑原帖并在开头用带颜色的引言块标明更新时间，方便跟帖读者快速了解最新动态。</p>$d_posting$,
        '发帖技巧 论坛编辑器 快捷发帖 标题 封面 回复可见 专题 草稿'
    ),
    (
        'community',
        'rules',
        '社区交流准则',
        '在马国记忆论坛与全站评论区发帖、回帖及分享链接时共同维护的底线规则与友善风气。',
        2,
        $d_rules$<p>马国记忆（EYPA）面向所有热爱小马与同人创作的朋友开放。为了守护一个安全、长久且彼此尊重的栖息地，在站内论坛及各作品评论区发表任何文字、图片或外部链接时，请共同遵守以下准则。</p>
<blockquote data-tone="red"><p><strong>不可触碰的社区红线：</strong>严禁发表任何涉及政治敏感、反动违法、恐怖主义与极端反社会的言论；严禁传播血腥暴力、猎奇恐怖及违背公序良俗的成人违规内容；严禁针对他人进行人身攻击、人肉开盒、泄露隐私或恶意威胁恐吓；严禁发布带有钓鱼诈骗、木马病毒或可能造成访问者财产与精神损失的链接及二维码。</p></blockquote>
<h2>一、日常交流细则</h2>
<ol>
<li><strong>友善包容，践行友谊精神：</strong>评论与探讨作品时请就事论事、斟酌言辞。很多时候说者无心、听者有意，请保持温和礼貌，不引战、不拉踩其他创作者或无关圈子，不煽动网络对立情绪。</li>
<li><strong>泛话题与外链分享：</strong>在对应版块原则上允许交流与《小马宝莉》无直接关联的日常兴趣话题，娱乐向作品也可按版块规范分享合规外部链接，但同样须遵守上述安全红线。</li>
<li><strong>尊重考核与拒绝刷屏：</strong>请勿在论坛或评论区公开剧透本站相关考核项目的试题与答案；请勿在评论区连续刷屏、重复倾倒高度相似的水贴内容。</li>
<li><strong>拒绝恶意擦边：</strong>任何试图通过谐音、暗语、拆字或变异图片试探上述红线的擦边行为，均按等同违规处理。</li>
</ol>
<h2>二、违规处置与举报反馈</h2>
<ul>
<li>管理团队与版主将视违规情节轻重，采取提醒警告、隐藏或删除违规内容、扣除站内积分、限制发帖/评论/上传权限直至永久封禁账号等处置措施。</li>
<li>当你发现违反本准则的内容时，请勿以暴制暴在楼内对骂，直接点击内容旁的<strong>「举报」</strong>按钮选择原因并补充说明，版主与管理员会在后台第一时间核实处理。</li>
</ul>
<p>感谢每一位同好对马国记忆的理解、守护，以及对同人文化收集、整理与传承所作出的贡献。</p>$d_rules$,
        '社区交流准则 论坛规则 评论规范 违规处罚 举报 禁言 封禁 友善交流'
    ),

    -- ==================== 分类 4：commerce（商城与商户） ====================
    (
        'commerce',
        'shopping',
        '周边商城购物、订单与售后指南',
        '在周边商城挑选同人制品、叠加店铺优惠结算、追踪物流收货、发表晒单评价，以及申请退款与平台介入保障。',
        0,
        $d_shopping$<p><a href="/market">周边商城</a> 汇集了经社区审核入驻的同人社团与创作者店铺，方便大家安全选购毛绒玩偶、徽章谷子、同人本画集等实体周边制品。</p>
<h2>一、挑选商品、购物车与优惠试算</h2>
<ul>
<li><strong>橱窗与分类浏览：</strong>商城首页展示新品上架、限时特惠与分类导购；进入单品页可切换不同规格（SKU）查看实时库存、单品限时折扣与买家真实晒单评价，喜欢的周边可先点亮「收藏」。</li>
<li><strong>店铺优惠自动叠加：</strong>将心仪的商品规格加入购物车后，前往 <a href="/account/addresses">收货地址簿</a> 添加并设为默认收货地址。提交结算前，系统会自动计算<strong>单品折扣、店铺满减活动与包邮门槛</strong>，清晰列出每家店铺的运费与应付明细（跨店合买会自动按店铺拆分为独立履约订单）。</li>
<li><strong>在线支付与状态同步：</strong>下单后可在 <a href="/account/orders">个人中心 → 我的订单</a> 选择站点支持的支付渠道完成付款；若支付完成后页面状态未即时刷新，点击订单详情内的「同步支付状态」即可主动核对到账结果。</li>
</ul>
<h2>二、物流追踪、确认收货与晒单评价</h2>
<p>商户登记发货后，你可以在订单时间线中查看快递公司与运单号。收到包裹查验无误后，点击<strong>「确认收货」</strong>完成交易，随后即可为订单中的每件商品撰写星级与图文晒单评价；若有疑问也可直接点击店铺页的「联系掌柜」发起站内私信沟通。</p>
<h2>三、售后退款、退货与平台介入</h2>
<p>如果在未发货前临时改变主意，或收货后发现发错货、运输破损等问题，可在订单详情或 <a href="/account/after-sales">个人中心 → 售后与退款</a> 发起维权申请：</p>
<ol>
<li><strong>仅退款 / 退货退款：</strong>按实际情况选择售后类型、填写原因并上传凭证说明。</li>
<li><strong>寄回退货登记：</strong>对于商户同意退货的申请，页面会展示店铺的专属退货收件地址；寄出包裹后在售后单内填入寄回物流单号，商户确认签收后系统即自动原路放行退款。</li>
<li><strong>平台客服裁决介入：</strong>若你与商户在协商过程中产生分歧（例如售后申请遭到不合理驳回），可在售后单内点击<strong>「申请平台介入」</strong>，由站点管理员调阅双方凭证与聊天记录进行公正裁决。</li>
</ol>$d_shopping$,
        '周边商城 购物 购物车 收货地址 满减 折扣 结算 支付 确认收货 商品评价 晒单 售后 退款 退货 平台介入'
    ),
    (
        'commerce',
        'merchant',
        '商户入驻、商品管理与结算提现',
        '面向同人制品社团与掌柜：从申请开店、Ctrl+K 快捷导航、多规格商品上架、促销配置到发货售后与资金提现。',
        1,
        $d_merchant$<p>如果你是同人周边创作者或制品社团主办，欢迎入驻马国记忆周边商城，拥有独立的店铺主页与专业履约工作台。</p>
<h2>一、提交入驻申请与进入商户中心</h2>
<ol>
<li>登录账号后前往 <a href="/account/merchant">个人中心 → 商户入驻</a>，如实填写店铺名称、主营同人品类说明与资质佐证材料并提交申请。</li>
<li>管理员审核通过后，你的账号即开通商户权限。随时点击左下角用户菜单中的<strong>「商户中心」</strong>入口，即可切换至专为掌柜设计的独立工作台（<a href="/merchant"><code>/merchant</code></a>）；需要回到社区前台时，同样从左下角用户菜单一键切回。</li>
</ol>
<blockquote data-tone="purple"><p><strong>效率技巧（<code>Ctrl + K</code> 全局命令面板）：</strong>在商户中心任意页面按下 <code>Ctrl + K</code>（macOS 为 <code>⌘ + K</code>）或点击顶栏搜索框，即可秒级检索并直达「新建商品」「运费设置」「退货地址」「满减活动」「登记发货」或「申请提现」等深层子功能。</p></blockquote>
<h2>二、开店必做的三项基础配置</h2>
<p>正式上架商品前，建议先前往 <a href="/merchant/settings">店铺设置</a> 完成三项基础配置：</p>
<ul>
<li><strong>店铺形象与客服：</strong>完善店铺头像、店招公告与买家咨询联系方式。</li>
<li><strong>运费与包邮门槛：</strong>配置店铺基础运费金额及满额包邮条件（未配置或设为 0 时按免运费计算）。</li>
<li><strong>售后退货收件地址：</strong>预设准确的退货收件人、电话与地址，买家获批退货时系统会自动向其展示该地址。</li>
</ul>
<h2>三、商品多规格工作区与促销活动</h2>
<ul>
<li><strong>一体化商品编辑：</strong>在 <a href="/merchant/products">商品管理</a> 中新建商品，可在同一工作区内上传多张主图、编写富文本图文详情，并灵活增删多个 <strong>SKU 规格</strong>（如“暮光闪闪款 / 15cm 坐姿”）、独立定价与库存数量。编辑完成后点击「提交审核」，审核通过即自动在商城橱窗上架销售，支持随时主动下架或调整库存。</li>
<li><strong>单品折扣与店铺满减：</strong>除了为单个商品配置限时折后价外，还可在 <a href="/merchant/promotions">营销活动</a> 中配置全店满减优惠，系统会在商品页与买家购物车自动醒目提示。</li>
</ul>
<h2>四、订单发货、售后处理与结算提现</h2>
<ul>
<li><strong>履约发货与评价互动：</strong>在 <a href="/merchant/orders">订单管理</a> 查看待发货订单，核对收件信息后填入快递公司及运单号即可完成发货；在 <a href="/merchant/evaluations">评价管理</a> 中可公开回复买家的晒单评价。</li>
<li><strong>及时响应售后：</strong>买家发起退款或退货后，请在 <a href="/merchant/after-sales">售后处理</a> 中查看明细，按实情同意退款、批准退货寄回或说明理由驳回。</li>
<li><strong>资金结算与提现：</strong>买家确认收货且订单度过售后保障期后，货款会自动计入店铺<strong>可提现余额</strong>。前往 <a href="/merchant/finance">资金结算</a> 绑定收款账户，满足提现门槛即可发起提现申请，由平台财务核对打款；尚未进入打款流程的申请可自主撤回。</li>
</ul>$d_merchant$,
        '商户入驻 开店 商户中心 Ctrl+K 店铺设置 运费 包邮 退货地址 商品管理 SKU 多规格 限时折扣 店铺满减 订单发货 售后处理 评价回复 资金结算 提现 收款账户'
    ),

    -- ==================== 分类 5：developers（开发者与开放接口） ====================
    (
        'developers',
        'openapi',
        '开放 API 总览与标准契约规范',
        '了解马国记忆开放 API 的覆盖边界、统一 JSON 资源信封、RFC 9457 错误处理、浏览器跨域直连与限流规则。',
        0,
        $d_openapi$<p>马国记忆（EUFrame NEXT）向社区开发者与创作者全面开放<strong>全站非管理后台的业务接口（<code>/api/v1/**</code>）</strong>。无论是编写个人归档脚本、群聊推送机器人，还是自己用喜欢的前端技术栈打造一套个性化第三方网页或客户端，均直接调用主站同一套实时演进的标准接口，不存在功能缩水的“阉割版外部接口”。</p>
<blockquote data-tone="blue"><p><strong>在线接口规范目录：</strong>全站 11 个业务域、260 个开放接口的路径、鉴权要求、请求参数与响应字段结构已实时同步至 <a href="/docs/reference">开放接口规范目录</a>，支持按模块与关键词即时检索；若需导入 Apifox、Postman 或代码生成器，可在目录页右上角一键导出标准 OpenAPI 3 JSON（<code>/api/v1/openapi.json</code>）。</p></blockquote>
<h2>一、开放范围与账号主权保护禁区</h2>
<p>除管理后台接口（<code>/api/v1/admin/**</code>）外，所有公开浏览接口与普通用户、创作者、版主及已入驻商户的业务接口均面向外部调用开放：</p>
<ul>
<li><strong>公开只读请求：</strong>站点开启游客浏览期间，内容流、作品详情、分类词条、全站搜索、论坛公开帖、用户文档与商城橱窗无需携带凭证即可直接发起 <code>GET</code> 请求。</li>
<li><strong>用户身份请求：</strong>在请求头携带有效的 <code>Authorization: Bearer &lt;token&gt;</code> 后，即可以该用户身份执行个性化推荐、评论弹幕、收藏、作品投稿、论坛发帖、商户履约及实时消息连接。</li>
</ul>
<blockquote data-tone="yellow"><p><strong>账号主权保护红线：</strong>为防止第三方应用令牌或本地脚本意外泄露导致账号被盗，任何 <code>Bearer</code> 令牌均<strong>无权访问</strong>以下仅限官方网页会话（<code>HttpOnly Cookie</code>）操作的高危入口：管理后台（<code>/api/v1/admin/**</code>）、修改密码（<code>/api/v1/me/password</code>）、更换绑定邮箱（<code>/api/v1/me/email/**</code>）以及开发者应用与令牌管理（<code>/api/v1/me/applications/**</code>、<code>/api/v1/me/tokens/**</code>、<code>/api/v1/me/authorizations/**</code>）。</p></blockquote>
<h2>二、统一请求与响应契约</h2>
<ul>
<li><strong>资源信封：</strong>返回 JSON 正文的 <code>/api/v1/**</code> 业务接口统一包裹在顶层 <code>{"data": ...}</code> 对象中；新建资源通常返回 <code>201 Created</code> 并在 <code>Location</code> 响应头给出新资源地址；无返回正文的写操作统一返回 <code>204 No Content</code>（空响应体）。</li>
<li><strong>64 位长整型安全：</strong>为避免 JavaScript 双精度浮点数超过 <code>2^53 - 1</code> 发生精度截断，响应中的业务主键与关联 ID 建议统一按字符串读取与传递。</li>
<li><strong>写操作幂等键：</strong>创建作品稿件（<code>POST /api/v1/content/articles</code>）、创建媒体上传会话（<code>POST /api/v1/media/uploads</code>）及商城结算（<code>POST /api/v1/checkouts</code>）支持或要求携带 <code>Idempotency-Key</code>（UUID）请求头；网络抖动超时重试同一操作时请复用原幂等键，避免重复建单。</li>
<li><strong>全链路请求标识：</strong>每次响应均返回 <code>X-Request-ID</code> 响应头，联调排障时凭该标识即可精确定位服务端日志。</li>
</ul>
<pre><code>{
  "data": {
    "id": "1024",
    "username": "twilight",
    "nickname": "暮光闪闪"
  }
}</code></pre>
<h2>三、RFC 9457 标准错误响应</h2>
<p>当参数校验不通过、令牌过期、权限不足或触发限流时，<code>/api/v1/**</code> 统一返回真实 HTTP 错误状态码与 <code>Content-Type: application/problem+json</code>（遵循 RFC 9457 标准），绝不出现“HTTP 200 里塞错误码”的反模式：</p>
<pre><code>{
  "type": "about:blank",
  "title": "Unauthorized",
  "status": 401,
  "detail": "访问令牌已过期，请刷新后重试",
  "code": "auth.access_expired",
  "requestId": "7f9c2d10-4b8e-4e1a-9c3b-0123456789ab"
}</code></pre>
<ul>
<li><code>status</code>：与 HTTP 状态码一致（<code>400</code> 参数错误、<code>401</code> 未认证或令牌失效、<code>403</code> 权限不足、<code>404</code> 资源不存在、<code>409</code> 并发版本或幂等冲突、<code>429</code> 请求过快）。</li>
<li><code>code</code>：稳定的机器可读错误码。例如收到 <code>401</code> 且 <code>code</code> 为 <code>auth.access_expired</code> 时，OAuth 客户端即可用 <code>refresh_token</code> 静默续期并重放请求。</li>
<li><code>detail</code>：可直接展示给终端用户的中文错误说明。</li>
</ul>
<h2>四、浏览器跨域直连（CORS）与速率限制</h2>
<ul>
<li><strong>纯前端网页跨域直连：</strong>开放 API 与 OAuth 令牌端点对外部网页来源开放无凭据跨域（<code>Access-Control-Allow-Origin: *</code>，浏览器物理上不会附带官网 Cookie）。社区开发者可直接用 Vue / React / Svelte 等纯静态网页通过 <code>Authorization: Bearer &lt;token&gt;</code> 直连主站后端。</li>
<li><strong>禁止混带双凭据：</strong>同一请求不得同时携带官网会话 Cookie 与 <code>Authorization: Bearer</code> 请求头，否则服务端将直接拒绝并返回 <code>400 Bad Request</code>。</li>
<li><strong>配额与退避：</strong>每个用户令牌会话默认享有每分钟 <code>300</code> 次业务 API 调用配额（受控媒体下载频次按通行证与站点策略独立计量）。若收到 <code>429 Too Many Requests</code>，请按响应头 <code>Retry-After</code> 给出的秒数延迟退避后再试。</li>
</ul>$d_openapi$,
        '开放API 总览 标准契约 ApiData data 资源信封 201 204 Idempotency-Key 幂等键 RFC 9457 problem+json auth.access_expired CORS 跨域 速率限制 429 Retry-After'
    ),
    (
        'developers',
        'oauth',
        '认证与授权：个人访问令牌与 OAuth 2.0 (PKCE)',
        '按自用脚本或第三方多用户客户端场景，选用 efp_ 个人访问令牌（PAT）或标准 OAuth 2.0 授权码 + PKCE 接入。',
        1,
        $d_oauth$<p>全站只有官方网页登录弹窗接触用户的账号密码。一切外部程序（包括第三方自制网页、移动或桌面客户端、命令行脚本与群聊机器人）均统一使用<strong>用户级 <code>Bearer</code> 访问令牌</strong>调用开放接口，详细入参与返回结构可随时查阅 <a href="/docs/reference">开放接口规范目录</a>。</p>
<blockquote data-tone="red"><p><strong>社区安全铁律：</strong>请永远只在马国记忆官方域名下输入账号密码。任何第三方网站或非官方客户端都不需要、也不应该向用户索要明文密码。</p></blockquote>
<h2>一、我该选哪种接入方式？</h2>
<ul>
<li><strong>个人访问令牌（Personal Access Token，简称 PAT，前缀 <code>efp_</code>）：</strong>适合<strong>开发者本人自用</strong>的无界面工具，如本地数据整理脚本、定时备份任务、群聊推送机器人或命令行接口联调。无需搭建回调地址，在个人中心一键生成即可调用。</li>
<li><strong>OAuth 2.0 授权码 + PKCE（<code>authorization_code</code>）：</strong>适合<strong>提供给其他社区成员登录使用</strong>的第三方网页前端、移动 App 或桌面软件。用户点击「使用马国记忆登录」后跳转至官网授权页确认，应用即可安全换取短期 <code>access_token</code> 与可轮换的 <code>refresh_token</code>。</li>
</ul>
<h2>二、方式 A：使用个人访问令牌（PAT）快速调用</h2>
<ol>
<li>在浏览器登录官网，打开 <a href="/account/applications">个人中心 → 开发者与访问凭证</a>。</li>
<li>在「个人访问令牌」卡片中填写便于识别的用途名称（如 <code>本地书签整理脚本</code>），选择有效时长（7 天至 365 天），点击生成。</li>
<li><strong>立即复制并妥善保存</strong>以 <code>efp_</code> 开头的完整令牌（服务端仅存储 SHA-256 哈希摘要，关闭弹窗后无法再次查看明文）。</li>
<li>调用任意开放接口时在请求头附上 <code>Authorization: Bearer efp_xxx...</code> 即可；若脚本停用或怀疑泄露，随时可在该页面一键吊销。</li>
</ol>
<pre><code>curl -X GET "https://next.eqmemory.cn/api/v1/me/profile" \
  -H "Authorization: Bearer efp_your_personal_access_token" \
  -H "Accept: application/json"</code></pre>
<h2>三、方式 B：使用 OAuth 2.0 + PKCE 接入第三方应用</h2>
<p>平台遵循 OAuth 2.1 安全实践，对所有客户端（包括纯前端公开客户端与带独立后端的机密客户端）统一强制要求 <strong>PKCE（RFC 7636，<code>S256</code> 摘要算法）</strong>，防止授权码在重定向途中被恶意截获。</p>
<h3>第 1 步：注册 OAuth 应用</h3>
<p>前往 <a href="/account/applications">个人中心 → 开发者与访问凭证</a> 创建应用并获取 <code>Client ID</code>：</p>
<ul>
<li><strong>公开客户端（Public Client）：</strong>适用于纯浏览器 SPA 网页、Flutter / 原生移动客户端或桌面软件。不签发 <code>Client Secret</code>（避免前端打包或客户端逆向泄露密钥），仅凭 <code>Client ID</code> + PKCE 换取令牌。</li>
<li><strong>机密客户端（Confidential Client）：</strong>适用于拥有独立安全后端服务器的 Web 应用。除 PKCE 外，换取和刷新令牌时须通过 HTTP Basic 提交 <code>Client ID</code> 与 <code>Client Secret</code>（前缀 <code>efs_</code>）。</li>
<li><strong>回调地址白名单（Redirect URIs）：</strong>必须与实际请求逐字符一致且不含 <code>#</code> 片段。线上 Web 应用须使用 <code>https://</code>；本地调试允许 <code>http://localhost</code> 或 <code>http://127.0.0.1</code>；原生应用可使用自定义私有协议（如 <code>myapp://oauth/callback</code>）。</li>
</ul>
<h3>第 2 步：生成 PKCE 校验对并发起授权跳转</h3>
<p>每次发起登录前随机生成 43～128 位的 <code>code_verifier</code>，计算 SHA-256 摘要的 Base64URL 无填充编码作为 <code>code_challenge</code>，再将浏览器导航至官网授权页 <code>/oauth/authorize</code>：</p>
<pre><code>function base64UrlEncode(bytes) {
  return btoa(String.fromCharCode(...new Uint8Array(bytes)))
    .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

const codeVerifier = base64UrlEncode(crypto.getRandomValues(new Uint8Array(32)))
const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(codeVerifier))
const codeChallenge = base64UrlEncode(digest)
const state = base64UrlEncode(crypto.getRandomValues(new Uint8Array(16)))

sessionStorage.setItem('oauth_code_verifier', codeVerifier)
sessionStorage.setItem('oauth_state', state)

const params = new URLSearchParams({
  response_type: 'code',
  client_id: '你的 Client ID',
  redirect_uri: 'https://your-app.example.com/oauth/callback',
  scope: 'site:user',
  code_challenge: codeChallenge,
  code_challenge_method: 'S256',
  state
})
window.location.assign('https://next.eqmemory.cn/oauth/authorize?' + params.toString())</code></pre>
<h3>第 3 步：用一次性授权码换取令牌</h3>
<p>用户点击「同意授权」后，浏览器会跳回 <code>redirect_uri?code=efc_...&amp;state=...</code>。客户端校验 <code>state</code> 一致后，在 5 分钟内向 <code>POST /api/oauth/token</code>（<code>application/x-www-form-urlencoded</code>）换取令牌：</p>
<pre><code># 公开客户端（纯前端网页 / 原生 App）：表单中携带 client_id
curl -X POST "https://next.eqmemory.cn/api/oauth/token" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  --data-urlencode "grant_type=authorization_code" \
  --data-urlencode "client_id=你的 Client ID" \
  --data-urlencode "code=回调收到的 code" \
  --data-urlencode "redirect_uri=https://your-app.example.com/oauth/callback" \
  --data-urlencode "code_verifier=先前保存的 codeVerifier"

# 机密客户端（有独立后端）：使用 HTTP Basic 传 client_id:client_secret，表单不再重复传 client_id
curl -X POST "https://next.eqmemory.cn/api/oauth/token" \
  --user "$CLIENT_ID:$CLIENT_SECRET" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  --data-urlencode "grant_type=authorization_code" \
  --data-urlencode "code=回调收到的 code" \
  --data-urlencode "redirect_uri=https://your-app.example.com/oauth/callback" \
  --data-urlencode "code_verifier=先前保存的 codeVerifier"</code></pre>
<p>遵循 IETF RFC 6749 / RFC 7009 标准，<code>/api/oauth/token</code> 与 <code>/api/oauth/revoke</code> 响应<strong>不包裹</strong> <code>data</code> 信封，直接输出标准协议字段：</p>
<pre><code>{
  "access_token": "eyJhbGciOi...",
  "refresh_token": "selector.verifier",
  "token_type": "Bearer",
  "expires_in": 900,
  "scope": "site:user"
}</code></pre>
<h3>第 4 步：令牌一次性轮换续期与主动吊销</h3>
<ul>
<li><strong>轮换续期（<code>grant_type=refresh_token</code>）：</strong><code>access_token</code> 有效期为 15 分钟（900 秒）。过期后向 <code>POST /api/oauth/token</code> 提交 <code>grant_type=refresh_token</code> 与当前 <code>refresh_token</code>。<strong>每次刷新都会作废旧刷新令牌并签发全新的 <code>refresh_token</code></strong>，客户端必须立即持久化覆盖旧值；若已作废的旧刷新令牌被重复提交，服务端将判定存在令牌盗用风险并立即终止整条授权会话链。</li>
<li><strong>退出吊销（<code>POST /api/oauth/revoke</code>）：</strong>用户在客户端退出登录时，请向 <code>POST /api/oauth/revoke</code> 提交 <code>token=&lt;refresh_token&gt;</code> 销毁会话；用户也可随时在官网「个人中心 → 开发者与访问凭证」中一键收回对该应用的授权。</li>
</ul>$d_oauth$,
        '认证与授权 个人访问令牌 PAT efp_ OAuth 2.0 PKCE S256 code_verifier code_challenge authorization_code refresh_token /oauth/authorize /api/oauth/token /api/oauth/revoke 公开客户端 机密客户端'
    ),
    (
        'developers',
        'integrations',
        '核心业务接口调用与实时通信导览',
        '串联内容发现、评论收藏、社区论坛、商城与商户履约、受控媒体直连许可及 WebSocket/STOMP 实时消息的典型调用链路。',
        2,
        $d_integrations$<p>取得 <code>Bearer</code> 访问令牌（或针对公开资源直接匿名请求）后，你可以自由组合各业务模块构建客户端功能。所有接口的完整查询参数、请求体与返回字段列表请直接在 <a href="/docs/reference">开放接口规范目录</a> 中按模块展开查阅，以下梳理最常遇到的几条多步串联链路：</p>
<h2>一、内容发现、分区阅读与全站搜索</h2>
<ul>
<li><strong>推荐与相似关联：</strong><code>GET /api/v1/recommendations</code> 在携带令牌时返回带推荐理由的个性化作品流，匿名时返回全站精选；浏览作品详情时可通过 <code>GET /api/v1/recommendations/related/{articleId}</code> 拉取关联推荐，并通过 <code>POST /api/v1/recommendations/exposures</code> 上报已曝光卡片以优化换一换去重。</li>
<li><strong>分区列表与分类树：</strong>先调用 <code>GET /api/v1/content/taxonomy</code> 获取五大分区（<code>VIDEO</code>、<code>MUSIC</code>、<code>GALLERY</code>、<code>LITERATURE</code>、<code>GAME</code>）的多维分类词条，再传入 <code>GET /api/v1/content/feed</code> 按分类、标签与排序分页读取。</li>
<li><strong>作品与章节阅读：</strong><code>GET /api/v1/content/articles/{articleId}</code> 返回作品主体元数据、视频分集、音乐音轨或图集图片列表；长篇文学作品请配合 <code>GET /api/v1/content/articles/{articleId}/chapters/{chapterId}</code> 按章加载正文，或调用 <code>/export</code> 下载电子书。</li>
<li><strong>综合检索：</strong><code>GET /api/v1/search/suggest</code> 提供实时输入联想，<code>GET /api/v1/search/result</code> 执行跨作品、论坛与用户的正式检索。</li>
</ul>
<h2>二、互动、论坛与商城/商户业务</h2>
<ul>
<li><strong>点赞、评论与弹幕：</strong><code>/api/v1/interaction/articles/{articleId}/**</code> 负责作品点赞与评论楼中楼；视频分集历史弹幕通过 <code>GET /api/v1/content/videos/episodes/{episodeId}/danmaku</code> 读取；默认收藏夹与浏览足迹分别位于 <code>/api/v1/collections/**</code> 与 <code>/api/v1/me/history/**</code>。</li>
<li><strong>社区论坛：</strong><code>/api/v1/forum/**</code> 覆盖版块列表、主题帖读写、问答最佳答案采纳、投票及版主辖区治理队列。</li>
<li><strong>周边商城与商户工作台：</strong>买家端通过 <code>/api/v1/commerce/storefront/**</code> 浏览商品，经 <code>POST /api/v1/commerce/orders/quote</code> 询价后调用 <code>POST /api/v1/checkouts</code>（携带 <code>Idempotency-Key</code>）幂等下单；已入驻商户账号还可通过同一枚用户令牌调用 <code>/api/v1/commerce/merchant/**</code> 在自研移动端或桌面工具中处理商品库存、订单发货与售后申请。</li>
</ul>
<h2>三、受控媒体直连许可与大文件分片上传</h2>
<p>马国记忆支持本地磁盘、S3 预签名直连与边缘网关验签直连等多种可插拔存储后端，同时由服务端统一把关通行证权限与下载频次。因此<strong>客户端切勿硬编码拼接底层对象存储域名</strong>：</p>
<ul>
<li><strong>读取预览或下载文件：</strong>调用 <code>POST /api/v1/media/{assetId}/grants</code>，在 JSON 请求体中指明用途（如在线播放/预览传 <code>{"purpose": "PREVIEW"}</code>，附件下载传 <code>{"purpose": "DOWNLOAD", "articleId": "1024"}</code>）。接口校验通过后会在 <code>data</code> 中返回短期有效的直连 <code>url</code> 及必要的附加请求头（如边缘网关短期票据 <code>headers.Authorization</code>）。客户端按返回的 <code>url</code> 与 <code>headers</code> 发起 <code>GET</code>，即可直接走边缘存储高速下载并支持 HTTP <code>Range</code> 音视频拖拽播放，不占用主站应用服务器带宽。</li>
<li><strong>大文件分片上传：</strong>调用 <code>POST /api/v1/media/uploads</code>（携带 <code>Idempotency-Key</code>）创建上传会话 → 对每个分片调用 <code>/parts/{partNumber}/authorization</code> 获取直传凭证（或走代理分片上传） → 全部分片完成后调用 <code>/complete</code> 校验合并生成媒体资产 ID。</li>
</ul>
<h2>四、实时私信、通知与弹幕（WebSocket / STOMP）</h2>
<p>由于浏览器原生 WebSocket 握手不便自定义常规 <code>Authorization</code> HTTP 头，实时通道统一采用一次性短期票据握手：</p>
<ol>
<li>携带 <code>Authorization: Bearer &lt;token&gt;</code> 请求 <code>POST /api/v1/auth/socket/ticket</code>，换取有效期 5 分钟的一次性票据 <code>data.ticket</code>。</li>
<li>建立至站点 <code>/api/ws</code> 端点的 STOMP 连接，在 STOMP <code>CONNECT</code> 帧头中填入 <code>Authorization: Bearer &lt;ticket&gt;</code>，即可实时收发个人私信、订阅系统通知推送与在线视频实时弹幕。</li>
</ol>$d_integrations$,
        '核心业务接口 推荐流 taxonomy feed 章节 检索 评论 弹幕 论坛 商城 商户工作台 media grants 媒体直连许可 分片上传 socket/ticket WebSocket STOMP'
    )
)
INSERT INTO content.document (
    category_id, slug, title, summary, body_html, search_text,
    status, position, created_by, updated_by, published_at
)
SELECT
    c.id,
    g.slug,
    g.title,
    g.summary,
    g.body_html,
    g.title || E'\n' || g.summary || E'\n' || g.search_text,
    'PUBLISHED',
    g.position,
    a.author_id,
    a.author_id,
    CURRENT_TIMESTAMP
FROM guide_docs g
JOIN content.document_category c ON c.slug = g.category_slug
CROSS JOIN author_candidate a
WHERE a.author_id IS NOT NULL
ON CONFLICT (slug) DO UPDATE
SET category_id = EXCLUDED.category_id,
    title = EXCLUDED.title,
    summary = EXCLUDED.summary,
    body_html = EXCLUDED.body_html,
    search_text = EXCLUDED.search_text,
    status = 'PUBLISHED',
    position = EXCLUDED.position,
    updated_at = CURRENT_TIMESTAMP,
    published_at = COALESCE(content.document.published_at, CURRENT_TIMESTAMP);
