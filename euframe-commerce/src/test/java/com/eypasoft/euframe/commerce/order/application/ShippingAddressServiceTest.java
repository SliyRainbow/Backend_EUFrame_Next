package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShippingAddressServiceTest {

    private static final long BUYER = 21L;
    private static final long SOMEONE_ELSE = 99L;

    private InMemoryShippingAddresses addresses;
    private ShippingAddressService service;

    @BeforeEach
    void setUp() {
        addresses = new InMemoryShippingAddresses();
        service = new ShippingAddressService(addresses);
    }

    private static Consignee consignee(String name) {
        return new Consignee(name, "13800000000", "浙江省", "杭州市", "西湖区", "文三路 100 号", "310012");
    }

    // ------------------------------------------------------------------
    // 默认地址
    // ------------------------------------------------------------------

    @Test
    void theFirstAddressBecomesTheDefaultEvenWithoutAsking() {
        // 添完一条就能直接下单，不必再点一次「设为默认」
        ShippingAddress created = service.create(BUYER, consignee("阿绫"), false);

        assertThat(created.defaultAddress()).isTrue();
        assertThat(service.listMine(BUYER)).singleElement()
                .satisfies(address -> assertThat(address.defaultAddress()).isTrue());
    }

    @Test
    void settingANewDefaultClearsTheOldOne() {
        ShippingAddress first = service.create(BUYER, consignee("阿绫"), false);
        ShippingAddress second = service.create(BUYER, consignee("赫星"), true);

        assertThat(second.defaultAddress()).isTrue();
        assertThat(addresses.findById(first.id()).orElseThrow().defaultAddress()).isFalse();
        // 任一时刻至多一个默认（真库里由部分唯一索引兜住）
        assertThat(service.listMine(BUYER).stream().filter(ShippingAddress::defaultAddress)).hasSize(1);
    }

    @Test
    void markingDefaultIsIdempotent() {
        ShippingAddress only = service.create(BUYER, consignee("阿绫"), true);

        assertThat(service.markDefault(BUYER, only.id()).defaultAddress()).isTrue();
        assertThat(service.listMine(BUYER)).hasSize(1);
    }

    @Test
    void editingTheDefaultAddressDoesNotSilentlyDropItsDefaultFlag() {
        // 一编辑就把自己的默认地址弄没了是最容易踩的坑：取消默认只能靠把另一条设为默认
        ShippingAddress created = service.create(BUYER, consignee("阿绫"), true);

        ShippingAddress updated = service.update(BUYER, created.id(), consignee("阿绫改"), false);

        assertThat(updated.defaultAddress()).isTrue();
        assertThat(updated.consignee().name()).isEqualTo("阿绫改");
    }

    @Test
    void defaultLookupFindsTheDefaultOne() {
        service.create(BUYER, consignee("阿绫"), true);
        service.create(BUYER, consignee("赫星"), true);

        assertThat(addresses.findDefaultOf(BUYER).orElseThrow().consignee().name()).isEqualTo("赫星");
    }

    // ------------------------------------------------------------------
    // 归属：不存在与不属于你都是 404
    // ------------------------------------------------------------------

    @Test
    void someoneElsesAddressIsNotFoundRatherThanForbidden() {
        long notMine = addresses.save(ShippingAddress.create(SOMEONE_ELSE, consignee("别人"), true)).id();

        // 403 等于确认「这个 id 存在，只是不属于你」，可以用来枚举他人的收货信息
        assertThatThrownBy(() -> service.update(BUYER, notMine, consignee("我"), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("收货地址不存在");
        assertThatThrownBy(() -> service.markDefault(BUYER, notMine))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("收货地址不存在");
        assertThatThrownBy(() -> service.delete(BUYER, notMine))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("收货地址不存在");
        // 真的没被改动
        assertThat(addresses.findById(notMine).orElseThrow().consignee().name()).isEqualTo("别人");
    }

    @Test
    void listMineOnlyReturnsMyOwnAddresses() {
        service.create(BUYER, consignee("阿绫"), true);
        addresses.save(ShippingAddress.create(SOMEONE_ELSE, consignee("别人"), true));

        assertThat(service.listMine(BUYER)).singleElement()
                .satisfies(address -> assertThat(address.consignee().name()).isEqualTo("阿绫"));
    }

    // ------------------------------------------------------------------
    // 上限与校验
    // ------------------------------------------------------------------

    @Test
    void theAddressBookHasAnUpperBound() {
        // 不设上限的话，一个脚本就能把别人的地址簿撑到无法使用
        for (int index = 0; index < ShippingAddressService.MAX_ADDRESSES_PER_USER; index++) {
            service.create(BUYER, consignee("收件人" + index), false);
        }

        assertThatThrownBy(() -> service.create(BUYER, consignee("再来一个"), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("最多只能保存");
    }

    @Test
    void aPhoneWithoutAnyDigitIsRejected() {
        // 格式只校验到「不可能是电话」为止：再严就会把合法用户挡在门外
        assertThatThrownBy(() -> new Consignee("阿绫", "打我电话", "浙江省", "杭州市", null, "文三路", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("联系电话格式不正确");
    }

    @Test
    void requiredPartsOfAnAddressAreTrimmedThenChecked() {
        // 粘贴带来的首尾空格不该算作已填写
        assertThatThrownBy(() -> new Consignee("  ", "13800000000", "浙江省", "杭州市", null, "文三路", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("收货人姓名不能为空");
        assertThatThrownBy(() -> new Consignee("阿绫", "13800000000", "浙江省", "杭州市", null, "   ", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("详细地址不能为空");
    }

    @Test
    void anOptionalDistrictIsAllowedAndFullAddressSkipsIt() {
        // 直辖市与部分地区确实只有两级
        Consignee twoLevels = new Consignee("阿绫", "13800000000", "北京市", "北京市", null, "建国路 1 号", null);

        assertThat(twoLevels.district()).isNull();
        assertThat(twoLevels.fullAddress()).isEqualTo("北京市北京市建国路 1 号");
    }
}
