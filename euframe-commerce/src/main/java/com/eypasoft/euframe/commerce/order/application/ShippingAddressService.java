package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.ShippingAddressPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 买家的收货地址簿。
 *
 * <p>归属只从登录身份取，接口不接受 userId 入参——让调用方声明自己是谁，
 * 随后任何一处漏校验都是越权。查不到与不属于你都返回 404：区分开就等于确认
 * 「这个 id 存在，只是不属于你」，可以用来枚举他人的收货信息。</p>
 */
@Service
public class ShippingAddressService {

    /** 一个人能存的地址上限。不设上限的话，一个脚本就能把别人的地址簿撑到无法使用。 */
    static final int MAX_ADDRESSES_PER_USER = 20;

    private final ShippingAddressPersistencePort addresses;

    public ShippingAddressService(ShippingAddressPersistencePort addresses) {
        this.addresses = addresses;
    }

    @Transactional(readOnly = true)
    public List<ShippingAddress> listMine(long userId) {
        return addresses.findByUser(userId);
    }

    /**
     * 新增。第一条地址自动成为默认——买家添完一条就能直接下单，不必再点一次「设为默认」。
     */
    @Transactional
    public ShippingAddress create(long userId, Consignee consignee, boolean makeDefault) {
        List<ShippingAddress> existing = addresses.findByUser(userId);
        if (existing.size() >= MAX_ADDRESSES_PER_USER) {
            throw new BusinessException(409, "commerce.address.limit_reached",
                    "最多只能保存 " + MAX_ADDRESSES_PER_USER + " 个收货地址");
        }
        boolean shouldBeDefault = makeDefault || existing.isEmpty();
        // 先清旧默认再写新的：uk_shipping_address_default 是部分唯一索引，
        // 反过来做会在写入的那一刻就撞上它。
        if (shouldBeDefault) {
            addresses.clearDefaultExcept(userId, ShippingAddress.UNSAVED_ID);
        }
        return addresses.save(ShippingAddress.create(userId, consignee, shouldBeDefault));
    }

    @Transactional
    public ShippingAddress update(long userId, long addressId, Consignee consignee, boolean makeDefault) {
        ShippingAddress address = requireMine(userId, addressId);
        if (makeDefault && !address.defaultAddress()) {
            addresses.clearDefaultExcept(userId, addressId);
        }
        // 已经是默认的地址不会因为这次编辑被取消默认：取消默认要靠「把另一条设为默认」，
        // 否则买家一编辑地址就可能把自己的默认地址弄没了。
        boolean stayDefault = makeDefault || address.defaultAddress();
        return addresses.save(address.withConsignee(consignee).withDefault(stayDefault));
    }

    /** 设为默认。 */
    @Transactional
    public ShippingAddress markDefault(long userId, long addressId) {
        ShippingAddress address = requireMine(userId, addressId);
        if (address.defaultAddress()) return address;
        addresses.clearDefaultExcept(userId, addressId);
        return addresses.save(address.withDefault(true));
    }

    /**
     * 删除。
     *
     * <p>已下过的订单不受影响——订单拿走的是收货信息的快照，不是对这条地址的引用。</p>
     */
    @Transactional
    public void delete(long userId, long addressId) {
        if (!addresses.deleteByIdAndUser(addressId, userId)) {
            throw new BusinessException(404, "commerce.address.not_found", "收货地址不存在");
        }
    }

    private ShippingAddress requireMine(long userId, long addressId) {
        return addresses.findById(addressId)
                .filter(address -> address.userId() == userId)
                .orElseThrow(() -> new BusinessException(404, "commerce.address.not_found", "收货地址不存在"));
    }
}
