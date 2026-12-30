package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantApplicationPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantApplication;
import com.eypasoft.euframe.commerce.merchant.domain.ShopProfile;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 入驻申请存储端口的 JPA 实现。
 *
 * <p>职责只有两件：实体与聚合互转、把领域分页翻译成 Spring Data 分页。
 * 任何业务判断都不该出现在这里——它们属于聚合。</p>
 */
@Component
class JpaMerchantApplicationStorageAdapter implements MerchantApplicationPersistencePort {

    private final MerchantApplicationRepository repository;
    private final Clock clock;

    @Autowired
    JpaMerchantApplicationStorageAdapter(MerchantApplicationRepository repository) {
        this(repository, Clock.systemUTC());
    }

    JpaMerchantApplicationStorageAdapter(MerchantApplicationRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public boolean hasPendingApplication(long applicantUserId) {
        return repository.existsByApplicantUserIdAndStatus(
                applicantUserId, MerchantApplicationStatus.PENDING.name());
    }

    @Override
    public MerchantApplication save(MerchantApplication application) {
        MerchantApplicationEntity entity = application.id() == MerchantApplication.UNSAVED_ID
                ? newEntity(application)
                : loadForUpdate(application.id());
        applyMutableState(entity, application);
        entity.setUpdatedAt(clock.instant());
        return toDomain(repository.save(entity));
    }

    @Override
    public Optional<MerchantApplication> findById(long applicationId) {
        return repository.findById(applicationId).map(JpaMerchantApplicationStorageAdapter::toDomain);
    }

    @Override
    public Optional<MerchantApplication> findLatestByApplicant(long applicantUserId) {
        return repository.findFirstByApplicantUserIdOrderByIdDesc(applicantUserId)
                .map(JpaMerchantApplicationStorageAdapter::toDomain);
    }

    @Override
    public PageResult<MerchantApplication> findByStatus(MerchantApplicationStatus status, PageWindow window) {
        Page<MerchantApplicationEntity> page = repository.findByStatusOrderByCreatedAtAscIdAsc(
                status.name(), PageRequest.of(window.number(), window.size()));
        List<MerchantApplication> content = page.getContent().stream()
                .map(JpaMerchantApplicationStorageAdapter::toDomain)
                .toList();
        return PageResult.of(content, window, page.getTotalElements());
    }

    @Override
    public long countByStatus(MerchantApplicationStatus status) {
        return repository.countByStatus(Objects.requireNonNull(status, "status").name());
    }

    private MerchantApplicationEntity newEntity(MerchantApplication application) {
        ShopProfile profile = application.profile();
        return new MerchantApplicationEntity(application.applicantUserId(), profile.shopName(),
                profile.intendedProducts(), application.formVersion(), application.extraFields(),
                application.status().name());
    }

    private MerchantApplicationEntity loadForUpdate(long applicationId) {
        return repository.findById(applicationId).orElseThrow(() ->
                // 聚合是调用方刚读出来的；此刻找不到说明并发删除或传错 id，属于程序缺陷。
                new IllegalStateException("merchant application disappeared before save: " + applicationId));
    }

    /**
     * 只回写会变的字段。
     *
     * <p>申请人、表单版本与扩展材料在提交后即固定：审核不该有机会改写申请内容，
     * 否则「申请人看到的」和「审核依据的」可能不是同一份。</p>
     */
    private static void applyMutableState(MerchantApplicationEntity entity, MerchantApplication application) {
        entity.setShopName(application.profile().shopName());
        entity.setIntendedProducts(application.profile().intendedProducts());
        entity.setStatus(application.status().name());
        entity.setReviewerUserId(application.reviewerUserId());
        entity.setReviewNote(application.reviewNote());
        entity.setReviewedAt(application.reviewedAt());
        entity.setMerchantId(application.merchantId());
    }

    private static MerchantApplication toDomain(MerchantApplicationEntity entity) {
        return MerchantApplication.rehydrate(
                entity.getId(),
                entity.getApplicantUserId(),
                new ShopProfile(entity.getShopName(), entity.getIntendedProducts()),
                entity.getFormVersion(),
                entity.getExtraFields(),
                MerchantApplicationStatus.valueOf(entity.getStatus()),
                entity.getReviewerUserId(),
                entity.getReviewNote(),
                entity.getReviewedAt(),
                entity.getMerchantId());
    }
}
