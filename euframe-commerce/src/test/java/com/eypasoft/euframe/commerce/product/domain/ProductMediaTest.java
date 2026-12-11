package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductMediaTest {

    private static ProductMedia.ProductAttribute attribute(String name, String value) {
        return new ProductMedia.ProductAttribute(name, value);
    }

    @Test
    void keepsTheOrderTheMerchantGave() {
        // 顺序就是买家看到的顺序，也是落库的 sort_order；这里不做任何重排
        ProductMedia media = new ProductMedia(List.of("/b.jpg", "/a.jpg", "/c.jpg"), List.of());

        assertThat(media.imageUrls()).containsExactly("/b.jpg", "/a.jpg", "/c.jpg");
    }

    @Test
    void dropsBlankAndDuplicateImagesInsteadOfRejectingTheWholeForm() {
        // 表单里留了空位、或同一张图选了两次，都不该让整次保存失败
        ProductMedia media = new ProductMedia(
                Arrays.asList("/a.jpg", "  ", null, "/a.jpg", " /b.jpg "), List.of());

        assertThat(media.imageUrls()).containsExactly("/a.jpg", "/b.jpg");
    }

    @Test
    void keepsTheFirstRowWhenAnAttributeNameRepeats() {
        // 表格里两行"尺寸"，买家无从判断哪行作数
        ProductMedia media = new ProductMedia(List.of(),
                List.of(attribute("尺寸", "40×80cm"), attribute("材质", "棉"), attribute("尺寸", "100×150cm")));

        assertThat(media.attributes()).containsExactly(attribute("尺寸", "40×80cm"), attribute("材质", "棉"));
    }

    @Test
    void trimsAttributeTextAndRejectsEmptyOnes() {
        assertThat(attribute("  尺寸 ", " 40×80cm ")).isEqualTo(attribute("尺寸", "40×80cm"));

        assertThatThrownBy(() -> attribute("   ", "40×80cm"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("参数名");
        assertThatThrownBy(() -> attribute("尺寸", " "))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("参数值");
    }

    @Test
    void rejectsOversizedValuesWithAReadableError() {
        String tooLongUrl = "/" + "x".repeat(ProductMedia.IMAGE_URL_MAX_LENGTH);

        assertThatThrownBy(() -> new ProductMedia(List.of(tooLongUrl), List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品图地址过长");
        assertThatThrownBy(() -> attribute("x".repeat(ProductMedia.ATTRIBUTE_NAME_MAX_LENGTH + 1), "v"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void capsTheListsSoOneProductCannotCarryAnEntireAlbum() {
        List<String> tooMany = IntStream.rangeClosed(0, ProductMedia.MAX_IMAGES)
                .mapToObj(i -> "/" + i + ".jpg").toList();

        assertThatThrownBy(() -> new ProductMedia(tooMany, List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("数量超出上限");
    }

    @Test
    void copiesDefensivelySoLaterMutationOfTheCallersListCannotLeakIn() {
        List<String> caller = new ArrayList<>(List.of("/a.jpg"));
        ProductMedia media = new ProductMedia(caller, List.of());
        caller.add("/sneaky.jpg");

        assertThat(media.imageUrls()).containsExactly("/a.jpg");
    }

    @Test
    void treatsNullListsAsEmptySoDraftsNeedNotCarryMedia() {
        ProductMedia media = new ProductMedia(null, null);

        assertThat(media.isEmpty()).isTrue();
        assertThat(media).isEqualTo(ProductMedia.empty());
    }

    @Test
    void normalizesOptionalShowcaseVideoAndValidatesLength() {
        ProductMedia withVideo = new ProductMedia("  /api/v1/media/5698/content  ", List.of("/a.jpg"), List.of());
        assertThat(withVideo.videoUrl()).isEqualTo("/api/v1/media/5698/content");
        assertThat(withVideo.isEmpty()).isFalse();

        ProductMedia blankVideo = new ProductMedia("   ", List.of(), List.of());
        assertThat(blankVideo.videoUrl()).isNull();
        assertThat(blankVideo.isEmpty()).isTrue();

        String oversized = "/" + "v".repeat(ProductMedia.VIDEO_URL_MAX_LENGTH);
        assertThatThrownBy(() -> new ProductMedia(oversized, List.of(), List.of()))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getMessageKey()).isEqualTo("commerce.product.video_url_too_long"));
    }
}
