package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleEventView;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleEvidenceView;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.BUYER;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.OTHER_BUYER;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.SHOPKEEPER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AfterSaleEvidenceServiceTest {

    private AfterSaleTestBed bed;

    @BeforeEach
    void setUp() {
        bed = new AfterSaleTestBed();
        bed.evidenceMedia.registerPrivateImage(101L, BUYER, "image/jpeg", 204_800L, 1200, 900);
        bed.evidenceMedia.registerPrivateImage(102L, BUYER, "image/png", 512_000L, 1600, 1200);
        bed.evidenceMedia.registerPrivateImage(103L, BUYER, "image/webp", 102_400L, 800, 600);
        bed.evidenceMedia.registerPrivateImage(104L, BUYER, "image/jpeg", 100_000L, 800, 600);
        bed.evidenceMedia.registerPrivateImage(105L, BUYER, "image/jpeg", 100_000L, 800, 600);
        bed.evidenceMedia.registerPrivateImage(106L, BUYER, "image/jpeg", 100_000L, 800, 600);
        bed.evidenceMedia.registerPrivateImage(107L, BUYER, "image/jpeg", 100_000L, 800, 600);
        bed.evidenceMedia.registerPrivateImage(201L, SHOPKEEPER, "image/png", 300_000L, 1080, 1080);
        bed.evidenceMedia.registerPrivateImage(301L, OTHER_BUYER, "image/jpeg", 120_000L, 640, 480);
    }

    @Test
    void fullDisputeTimelineReturnsOrderedEvidencesToBuyerMerchantAndAdmin() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);

        // 1. 买家提交退货退款并附带 2 张凭证（含重复 ID，应按提交顺序去重）
        AfterSaleView opened = bed.buyer.request(BUYER, order.id(), AfterSaleType.RETURN_AND_REFUND,
                "手办底座断裂", List.of(102L, 101L, 102L));

        // 2. 商户拒绝并附带 1 张反证图片
        bed.merchant.reject(SHOPKEEPER, opened.id(), "发货前质检完好", List.of(201L));

        // 3. 买家申请平台介入并附带申诉说明与补充凭证
        AfterSaleView escalated = bed.buyer.escalate(BUYER, opened.id(), "外箱无破损，内盒断件", List.of(103L));
        assertThat(escalated.status()).isEqualTo(AfterSaleStatus.ESCALATED);

        // 买家、商户、平台管理员看到的共享时间线完全一致
        for (AfterSaleDetail detail : List.of(
                bed.buyer.get(BUYER, opened.id()),
                bed.merchant.get(SHOPKEEPER, opened.id()),
                bed.platform.get(opened.id()))) {
            assertThat(detail.timeline()).hasSize(3);

            AfterSaleEventView openEvent = detail.timeline().get(0);
            assertThat(openEvent.to()).isEqualTo(AfterSaleStatus.REQUESTED);
            assertThat(openEvent.evidences()).containsExactly(
                    new AfterSaleEvidenceView(102L, "/api/v1/media/102/content", "image/png", 512_000L, 1600, 1200),
                    new AfterSaleEvidenceView(101L, "/api/v1/media/101/content", "image/jpeg", 204_800L, 1200, 900));

            AfterSaleEventView rejectEvent = detail.timeline().get(1);
            assertThat(rejectEvent.to()).isEqualTo(AfterSaleStatus.REJECTED);
            assertThat(rejectEvent.note()).isEqualTo("发货前质检完好");
            assertThat(rejectEvent.evidences()).containsExactly(
                    new AfterSaleEvidenceView(201L, "/api/v1/media/201/content", "image/png", 300_000L, 1080, 1080));

            AfterSaleEventView escalateEvent = detail.timeline().get(2);
            assertThat(escalateEvent.to()).isEqualTo(AfterSaleStatus.ESCALATED);
            assertThat(escalateEvent.note()).isEqualTo("外箱无破损，内盒断件");
            assertThat(escalateEvent.evidences()).containsExactly(
                    new AfterSaleEvidenceView(103L, "/api/v1/media/103/content", "image/webp", 102_400L, 800, 600));
        }
    }

    @Test
    void enforcesMaxSixImagesPerEventOnClaimEscalationAndReject() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);

        assertThatThrownBy(() -> bed.buyer.request(BUYER, order.id(), AfterSaleType.RETURN_AND_REFUND, "破损",
                List.of(101L, 102L, 103L, 104L, 105L, 106L, 107L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_too_many");

        // 正好 6 张允许通过
        AfterSaleView opened = bed.buyer.request(BUYER, order.id(), AfterSaleType.RETURN_AND_REFUND, "破损",
                List.of(101L, 102L, 103L, 104L, 105L, 106L));
        assertThat(bed.buyer.get(BUYER, opened.id()).timeline().getFirst().evidences()).hasSize(6);

        // 商户拒绝超过 6 张被拒绝
        assertThatThrownBy(() -> bed.merchant.reject(SHOPKEEPER, opened.id(), "拒绝",
                List.of(101L, 102L, 103L, 104L, 105L, 106L, 107L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_too_many");

        bed.merchant.reject(SHOPKEEPER, opened.id(), "拒绝");

        // 升级超过 6 张被拒绝
        assertThatThrownBy(() -> bed.buyer.escalate(BUYER, opened.id(), "补充",
                List.of(101L, 102L, 103L, 104L, 105L, 106L, 107L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_too_many");
    }

    @Test
    void rejectsNonOwnerPublicOversizedAndUnsupportedEvidenceAssets() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);

        // 非本人资产 -> 403
        assertThatThrownBy(() -> bed.buyer.request(BUYER, order.id(), AfterSaleType.REFUND_ONLY, "破损",
                List.of(301L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(403, "commerce.after_sale.evidence_forbidden");

        // PUBLIC_IMAGE -> 400
        bed.evidenceMedia.register(new InMemoryAfterSaleEvidenceMedia.StoredAsset(
                401L, BUYER, true, true, true, "image/jpeg", 1024L, 800, 600));
        assertThatThrownBy(() -> bed.buyer.request(BUYER, order.id(), AfterSaleType.REFUND_ONLY, "破损",
                List.of(401L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_must_be_private");

        // 超过 15 MB -> 400
        bed.evidenceMedia.register(new InMemoryAfterSaleEvidenceMedia.StoredAsset(
                402L, BUYER, true, false, true, "image/png",
                AfterSaleEvidenceMediaPort.MAX_IMAGE_BYTES + 1, 4000, 3000));
        assertThatThrownBy(() -> bed.buyer.request(BUYER, order.id(), AfterSaleType.REFUND_ONLY, "破损",
                List.of(402L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_too_large");

        // 不支持的 MIME（GIF）-> 400
        bed.evidenceMedia.register(new InMemoryAfterSaleEvidenceMedia.StoredAsset(
                403L, BUYER, true, false, true, "image/gif", 1024L, 200, 200));
        assertThatThrownBy(() -> bed.buyer.request(BUYER, order.id(), AfterSaleType.REFUND_ONLY, "破损",
                List.of(403L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.evidence_unsupported_type");

        // 商户拒绝提交买家的图片 -> 403
        AfterSaleView opened = bed.buyer.request(BUYER, order.id(), AfterSaleType.REFUND_ONLY, "破损");
        assertThatThrownBy(() -> bed.merchant.reject(SHOPKEEPER, opened.id(), "拒绝", List.of(101L)))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(403, "commerce.after_sale.evidence_forbidden");
    }

    @Test
    void backwardCompatibleTextOnlyClaimRejectAndEmptyEscalationWork() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);

        AfterSaleView opened = bed.buyer.request(BUYER, order.id(), AfterSaleType.REFUND_ONLY, "不想要了");
        bed.merchant.reject(SHOPKEEPER, opened.id(), "已拆封");
        AfterSaleView escalated = bed.buyer.escalate(BUYER, opened.id());

        assertThat(escalated.status()).isEqualTo(AfterSaleStatus.ESCALATED);
        AfterSaleDetail detail = bed.buyer.get(BUYER, opened.id());
        assertThat(detail.timeline()).allSatisfy(event -> assertThat(event.evidences()).isEmpty());
        assertThat(detail.timeline().getLast().note()).isNull();
    }

    @Test
    void escalationRebuttalNoteOver500CharsIsRejected() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView opened = bed.buyer.request(BUYER, order.id(), AfterSaleType.REFUND_ONLY, "破损");
        bed.merchant.reject(SHOPKEEPER, opened.id(), "发货完好");

        String tooLong = "x".repeat(AfterSale.TEXT_MAX_LENGTH + 1);
        assertThatThrownBy(() -> bed.buyer.escalate(BUYER, opened.id(), tooLong, List.of()))
                .isInstanceOf(BusinessException.class)
                .extracting("status", "messageKey")
                .containsExactly(400, "commerce.after_sale.note_too_long");
    }
}
