package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserProfileResponse;
import com.eypasoft.euframe.user.identity.application.query.UserProfileView;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UserProfileResponseJsonContractTest {

    private final ObjectMapper mapper = JsonMapper.builder().build();

    @Test
    void storefrontMerchantIdSerializesAsStringAndIncludesSummaryFields() throws Exception {
        var view = new UserProfileView();
        view.setId(7L);
        view.setStorefront(new UserProfileView.StorefrontSummary(Long.MAX_VALUE, "云端手作铺", 4L));

        UserProfileResponse response = UserProfileResponse.from(view);
        var tree = mapper.readTree(mapper.writeValueAsString(response));

        var storefront = tree.path("storefront");
        assertThat(storefront.isObject()).isTrue();
        assertThat(storefront.path("merchantId").isTextual()).isTrue();
        assertThat(storefront.path("merchantId").asText()).isEqualTo("9223372036854775807");
        assertThat(storefront.path("shopName").asText()).isEqualTo("云端手作铺");
        assertThat(storefront.path("activeProductCount").asLong()).isEqualTo(4L);
    }

    @Test
    void storefrontIsNullWhenNotPresentOnProfileView() throws Exception {
        var view = new UserProfileView();
        view.setId(7L);

        UserProfileResponse response = UserProfileResponse.from(view);
        var tree = mapper.readTree(mapper.writeValueAsString(response));

        assertThat(tree.path("storefront").isNull()).isTrue();
    }
}
