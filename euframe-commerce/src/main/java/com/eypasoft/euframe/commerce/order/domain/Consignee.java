package com.eypasoft.euframe.commerce.order.domain;

import com.eypasoft.euframe.commerce.common.CommerceTextRules;
import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 收货人、联系方式和省市区地址的共享值对象。
 *
 * <p>{@link ShippingAddress} 使用可修改的地址簿信息，{@link OrderShipment} 保存成交快照，
 * 两者复用相同校验。区县字段可空，以支持仅有两级行政区划的地址。</p>
 */
public record Consignee(
        String name,
        String phone,
        String province,
        String city,
        String district,
        String detail,
        String postalCode
) {
    public static final int NAME_MAX_LENGTH = 60;
    public static final int PHONE_MAX_LENGTH = 30;
    public static final int REGION_MAX_LENGTH = 40;
    public static final int DETAIL_MAX_LENGTH = 200;
    public static final int POSTAL_CODE_MAX_LENGTH = 12;

    public Consignee {
        name = CommerceTextRules.requireText(name, NAME_MAX_LENGTH,
                "commerce.address.receiver_name_required", "收货人姓名不能为空",
                "commerce.address.receiver_name_required_too_long", "收货人姓名不能为空（最多 " + NAME_MAX_LENGTH + " 字）");
        phone = CommerceTextRules.requireText(phone, PHONE_MAX_LENGTH,
                "commerce.address.receiver_phone_required", "联系电话不能为空",
                "commerce.address.receiver_phone_required_too_long", "联系电话不能为空（最多 " + PHONE_MAX_LENGTH + " 字）");
        province = CommerceTextRules.requireText(province, REGION_MAX_LENGTH,
                "commerce.address.region_required", "所在地区不能为空",
                "commerce.address.region_required_too_long", "所在地区不能为空（最多 " + REGION_MAX_LENGTH + " 字）");
        city = CommerceTextRules.requireText(city, REGION_MAX_LENGTH,
                "commerce.address.region_required", "所在地区不能为空",
                "commerce.address.region_required_too_long", "所在地区不能为空（最多 " + REGION_MAX_LENGTH + " 字）");
        detail = CommerceTextRules.requireText(detail, DETAIL_MAX_LENGTH,
                "commerce.address.detail_required", "详细地址不能为空",
                "commerce.address.detail_required_too_long", "详细地址不能为空（最多 " + DETAIL_MAX_LENGTH + " 字）");
        district = CommerceTextRules.optionalText(district, REGION_MAX_LENGTH,
                "commerce.address.region_too_long", "所在地区过长");
        postalCode = CommerceTextRules.optionalText(postalCode, POSTAL_CODE_MAX_LENGTH,
                "commerce.address.postal_code_too_long", "邮政编码过长");

        // 格式只校验到「不可能是电话」为止：一个数字都没有的必然填错了。
        // 再严就要区分手机/座机/国际号码，把合法用户挡在门外的代价远大于收益。
        if (phone.chars().noneMatch(Character::isDigit)) {
            throw new BusinessException(400, "commerce.address.receiver_phone_invalid", "联系电话格式不正确");
        }
    }

    /** 面单上的一行地址：省市区详址，空的区级不留多余空格。 */
    public String fullAddress() {
        StringBuilder text = new StringBuilder(province).append(city);
        if (district != null) text.append(district);
        return text.append(detail).toString();
    }
}
