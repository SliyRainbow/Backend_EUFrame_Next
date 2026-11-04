package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MerchantShippingServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long SUSPENDED = 12L;
    private static final long SUSPENDED_KEEPER = 32L;
    private static final long STRANGER = 99L;
    private static final ShippingPolicy EIGHT = new ShippingPolicy(new BigDecimal("8"), 80L, new BigDecimal("99"), null);

    private final InMemoryShippingPolicies policies = new InMemoryShippingPolicies();
    private final MerchantShippingService service = policies.service(new MerchantStorageStub(MERCHANT, SHOPKEEPER)
            .withShop(SUSPENDED, SUSPENDED_KEEPER, MerchantStatus.SUSPENDED));

    @Test
    void aShopThatNeverSetShippingShipsForFree() {
        assertThat(service.mine(SHOPKEEPER)).isEqualTo(ShippingPolicy.FREE);
        assertThat(service.policyOf(MERCHANT)).isEqualTo(ShippingPolicy.FREE);
    }

    @Test
    void theShopkeeperReplacesTheWholePolicy() {
        service.save(SHOPKEEPER, EIGHT);

        assertThat(service.mine(SHOPKEEPER)).isEqualTo(EIGHT);
        // 一次查齐一批店：没设过的也有一份（包邮）
        Map<Long, ShippingPolicy> batch = service.policiesOf(List.of(MERCHANT, SUSPENDED));
        assertThat(batch).containsEntry(MERCHANT, EIGHT).containsEntry(SUSPENDED, ShippingPolicy.FREE);
    }

    @Test
    void onlyAShopThatIsStillSellingChangesItsShipping() {
        // 运费是卖价的一部分：暂停的店能看、不能改（与改商品同一规则）
        assertThat(service.mine(SUSPENDED_KEEPER)).isEqualTo(ShippingPolicy.FREE);
        assertThatThrownBy(() -> service.save(SUSPENDED_KEEPER, EIGHT)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("不可经营");
        assertThatThrownBy(() -> service.save(STRANGER, EIGHT)).isInstanceOf(BusinessException.class);
    }
}
