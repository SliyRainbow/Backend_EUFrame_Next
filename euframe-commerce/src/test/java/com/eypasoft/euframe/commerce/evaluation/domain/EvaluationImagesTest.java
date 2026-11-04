package com.eypasoft.euframe.commerce.evaluation.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 买家晒图的地址规则。
 *
 * <p>用例与数据库 CHECK（{@code ck_product_evaluation_image_url}）逐条对应：两边任何一边放宽，
 * 另一边就会在落库时变成 500，或者变成一个挡不住的口子。</p>
 */
class EvaluationImagesTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "https://cdn.eqmemory.cn/uploads/2026/02/a.jpg",
            "/api/content/media-assets/9001/content",
            "https://cdn.example.com:8443/a.jpg"
    })
    void acceptsTheTwoShapesTheUploadEndpointProduces(String url) {
        assertThat(new EvaluationImages(List.of(url)).urls()).containsExactly(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://cdn.example.com/a.jpg",       // https 站点上显示不出来，也不该出现
            "javascript:alert(1)",               // 注入载体
            "data:image/png;base64,AAAA",        // 注入载体，也会把整张图塞进库
            "https://user:pass@evil.com/a.jpg",  // 凭据段常用来伪装域名
            "/api/uploads/../../etc/passwd",     // 跳目录
            "/api/other/a.png",                  // 本站其它路由
            "//cdn.example.com/a.jpg",           // 协议相对，数据库同样拒绝
            "https://cdn.example.com",           // 裸域名不是一张图
            "HTTPS://cdn.example.com/a.jpg"      // 大写前缀：数据库正则区分大小写
    })
    void rejectsEverythingElse(String url) {
        assertThatThrownBy(() -> new EvaluationImages(List.of(url)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("评价图片地址无效");
    }

    @Test
    void keepsUploadOrderAndDropsBlanksAndRepeats() {
        EvaluationImages images = new EvaluationImages(Arrays.asList(
                "https://cdn.example.com/b.jpg", " ", null, "https://cdn.example.com/a.jpg",
                "https://cdn.example.com/b.jpg"));

        assertThat(images.urls()).containsExactly("https://cdn.example.com/b.jpg", "https://cdn.example.com/a.jpg");
    }

    @Test
    void capsAtANineGrid() {
        List<String> ten = IntStream.range(0, EvaluationImages.MAX_IMAGES + 1)
                .mapToObj(index -> "https://cdn.example.com/" + index + ".jpg")
                .toList();

        assertThatThrownBy(() -> new EvaluationImages(ten))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("最多 9 张");
    }

    @Test
    void treatsNullAsNoImages() {
        assertThat(new EvaluationImages(null).isEmpty()).isTrue();
        assertThat(new EvaluationImages(null)).isEqualTo(EvaluationImages.none());
    }
}
