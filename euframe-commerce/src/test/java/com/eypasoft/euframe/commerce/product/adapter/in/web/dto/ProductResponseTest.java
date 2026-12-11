package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView.ProductAttributeView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 商户与后台看到的商品：编辑表单要原样带回的东西一样不能少，处置人只给后台。 */
class ProductResponseTest {

    private static final ProductView PRODUCT = new ProductView(1L, 11L, 3L, "抱枕", null, null, null,
            "/api/v1/media/5698/content",
            ProductStatus.LISTED, 42L, null, null, Instant.parse("2026-10-01T08:00:00Z"), List.of(),
            List.of("https://cdn.example.com/1.png", "https://cdn.example.com/2.png"),
            List.of(new ProductAttributeView("尺寸", "40×80cm")));

    @Test
    void theMerchantGetsBackTheGalleryAttributesAndCategoryItHasToResubmit() {
        ProductResponse response = ProductResponse.ofMerchant(PRODUCT);

        // 编辑是整体替换：这里少了哪样，「只改个标题」就会把哪样清空
        assertThat(response.videoUrl()).isEqualTo("/api/v1/media/5698/content");
        assertThat(response.imageUrls()).containsExactly("https://cdn.example.com/1.png",
                "https://cdn.example.com/2.png");
        assertThat(response.attributes()).containsExactly(new ProductAttributeView("尺寸", "40×80cm"));
        assertThat(response.categoryId()).isEqualTo(3L);
        assertThat(response.reviewerUserId()).isNull();
    }

    @Test
    void theAdminAlsoSeesWhoDecided() {
        ProductResponse response = ProductResponse.ofAdmin(PRODUCT);

        assertThat(response.imageUrls()).hasSize(2);
        assertThat(response.reviewerUserId()).isEqualTo(42L);
    }
}
