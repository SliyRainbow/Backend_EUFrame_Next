package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.application.port.in.MerchantApplicationView;
import com.eypasoft.euframe.commerce.application.port.in.ReviewMerchantApplicationUseCase;
import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantApplicationPersistencePort;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantApplication;
import com.eypasoft.euframe.commerce.merchant.domain.NewMerchant;
import com.eypasoft.euframe.commerce.merchant.domain.ShopProfile;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 入驻申请的编排层：取出聚合、调用一次意图方法、写回。
 *
 * <p>业务规则本身在 {@link MerchantApplication} 里，这里只负责事务边界、
 * 存储协作与视图转换。判断散进来会出现两处规则各自演化——聚合说不能自审，
 * 服务层却漏判一条路径。</p>
 */
@Service
public class MerchantOnboardingService implements ReviewMerchantApplicationUseCase {

    /** 当前入驻表单的版本。新增材料时递增，历史行仍按自己那一版解释 extraFields。 */
    public static final int CURRENT_FORM_VERSION = 1;

    private final MerchantApplicationPersistencePort applications;
    private final MerchantPersistencePort merchants;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;

    public MerchantOnboardingService(MerchantApplicationPersistencePort applications,
                                     MerchantPersistencePort merchants) {
        this(applications, merchants, RuntimeSettingsProvider.DEFAULTS, Clock.systemUTC());
    }

    MerchantOnboardingService(MerchantApplicationPersistencePort applications,
                              MerchantPersistencePort merchants,
                              Clock clock) {
        this(applications, merchants, RuntimeSettingsProvider.DEFAULTS, clock);
    }

    @Autowired
    public MerchantOnboardingService(MerchantApplicationPersistencePort applications,
                                     MerchantPersistencePort merchants,
                                     RuntimeSettingsProvider runtimeSettings) {
        this(applications, merchants, runtimeSettings, Clock.systemUTC());
    }

    MerchantOnboardingService(MerchantApplicationPersistencePort applications,
                              MerchantPersistencePort merchants,
                              RuntimeSettingsProvider runtimeSettings,
                              Clock clock) {
        this.applications = applications;
        this.merchants = merchants;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.clock = clock;
    }

    /**
     * 提交入驻申请。
     *
     * <p>两道前置检查都只是给用户的友好提示，真正的并发防线在数据库：
     * 待审唯一性靠 {@code uk_merchant_application_pending} 部分唯一索引，
     * 一人一户靠 {@code uk_merchant_owner}。并发下走到这两条约束时会抛
     * DataIntegrityViolationException，由全局异常处理转成 409。</p>
     */
    @Transactional
    public MerchantApplicationView submit(long applicantUserId, ShopProfile profile, Map<String, Object> extraFields) {
        if (!runtimeSettings.mallEnabled()) {
            throw new BusinessException(403, "commerce.mall_disabled", "商城暂未开放");
        }
        if (merchants.existsByOwner(applicantUserId)) {
            throw new BusinessException(409, "commerce.merchant.already_onboarded", "你已经开通过店铺了");
        }
        if (applications.hasPendingApplication(applicantUserId)) {
            throw new BusinessException(409, "commerce.merchant.application_pending", "你已有一份入驻申请正在审核中");
        }
        MerchantApplication submitted = MerchantApplication.submit(
                applicantUserId, profile, CURRENT_FORM_VERSION, extraFields);
        return toView(applications.save(submitted));
    }

    /** 申请人撤回自己的待审申请。 */
    @Transactional
    public MerchantApplicationView withdraw(long applicationId, long requestedByUserId) {
        MerchantApplication application = load(applicationId);
        application.withdraw(requestedByUserId);
        return toView(applications.save(application));
    }

    /** 申请人查看自己最近一次申请的处理结果；从未申请过时为空。 */
    @Transactional(readOnly = true)
    public Optional<MerchantApplicationView> findLatestOf(long applicantUserId) {
        return applications.findLatestByApplicant(applicantUserId)
                .map(MerchantOnboardingService::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<MerchantApplicationView> list(MerchantApplicationStatus status, PageWindow window) {
        return applications.findByStatus(status, window).map(MerchantOnboardingService::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public long count(MerchantApplicationStatus status) {
        return applications.countByStatus(Objects.requireNonNull(status, "status"));
    }

    @Override
    @Transactional(readOnly = true)
    public MerchantApplicationView get(long applicationId) {
        return toView(load(applicationId));
    }

    @Override
    @Transactional
    public MerchantApplicationView approve(long applicationId, long reviewerUserId, String note) {
        MerchantApplication application = load(applicationId);
        // 先校验待审状态与非自审约束，通过后再创建商户主体，避免无效审批先行插入商户或触发唯一约束异常。
        application.requireApprovable(reviewerUserId);
        long merchantId = merchants.create(NewMerchant.fromApplication(application));
        application.approve(reviewerUserId, merchantId, note, clock.instant());
        return toView(applications.save(application));
    }

    @Override
    @Transactional
    public MerchantApplicationView reject(long applicationId, long reviewerUserId, String reason) {
        MerchantApplication application = load(applicationId);
        application.reject(reviewerUserId, reason, clock.instant());
        return toView(applications.save(application));
    }

    private MerchantApplication load(long applicationId) {
        return applications.findById(applicationId).orElseThrow(() ->
                new BusinessException(404, "commerce.merchant.application_not_found", "入驻申请不存在"));
    }

    private static MerchantApplicationView toView(MerchantApplication application) {
        return new MerchantApplicationView(
                application.id(),
                application.applicantUserId(),
                application.profile().shopName(),
                application.profile().intendedProducts(),
                application.formVersion(),
                application.extraFields(),
                application.status(),
                application.reviewerUserId(),
                application.reviewNote(),
                application.reviewedAt(),
                application.merchantId());
    }
}
