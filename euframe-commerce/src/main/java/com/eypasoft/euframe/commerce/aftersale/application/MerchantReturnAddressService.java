package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.ReturnAddressPersistencePort;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 店主维护本店的退货地址：同意退货退款时，买家就照着它寄回。
 *
 * <p>被平台暂停的店也能改：它仍要答复售后，地址不对买家就寄不回来。关闭的店不能。</p>
 */
@Service
public class MerchantReturnAddressService {

    private final ReturnAddressPersistencePort returnAddresses;
    private final MerchantWorkspaceService workspace;

    MerchantReturnAddressService(ReturnAddressPersistencePort returnAddresses, MerchantWorkspaceService workspace) {
        this.returnAddresses = returnAddresses;
        this.workspace = workspace;
    }

    /** 本店的退货地址；还没设时为空。 */
    @Transactional(readOnly = true)
    public Optional<Consignee> get(long userId) {
        return returnAddresses.findByMerchant(workspace.requireMerchant(userId).id());
    }

    /** 整份替换。已经同意了的退货不受影响：售后单里存的是同意那一刻的快照。 */
    @Transactional
    public Consignee save(long userId, Consignee returnAddress) {
        return returnAddresses.save(workspace.requireFulfillingMerchant(userId).id(), returnAddress);
    }
}
