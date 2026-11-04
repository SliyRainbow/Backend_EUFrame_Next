package com.eypasoft.euframe.commerce.order.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 收货人信息：东西送给谁、送到哪、怎么联系。
 *
 * <p>地址簿条目（{@link ShippingAddress}）与订单的发货记录（{@link OrderShipment}）
 * 装的是同一份数据，差别只在前者可改、后者是成交时刻的快照。抽成值对象是为了
 * 让「怎样算一份有效的收货信息」只有一处定义——两边各写一遍校验，迟早分叉成
 * 「地址簿存得下、下单时却被拒」这种自相矛盾。</p>
 *
 * <p>行政区划拆成省/市/区三项而不是一整串：前端本就是三级联动分别采集的，
 * 拆开不增加采集成本，却让「按省看销量」「对接快递面单」不必回头改表。
 * {@code district} 可空——直辖市与部分地区确实只有两级。</p>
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
        name = requireText(name, NAME_MAX_LENGTH, "commerce.address.receiver_name_required", "收货人姓名不能为空");
        phone = requireText(phone, PHONE_MAX_LENGTH, "commerce.address.receiver_phone_required", "联系电话不能为空");
        province = requireText(province, REGION_MAX_LENGTH, "commerce.address.region_required", "所在地区不能为空");
        city = requireText(city, REGION_MAX_LENGTH, "commerce.address.region_required", "所在地区不能为空");
        detail = requireText(detail, DETAIL_MAX_LENGTH, "commerce.address.detail_required", "详细地址不能为空");
        district = optionalText(district, REGION_MAX_LENGTH, "commerce.address.region_too_long", "所在地区过长");
        postalCode = optionalText(postalCode, POSTAL_CODE_MAX_LENGTH, "commerce.address.postal_code_too_long", "邮政编码过长");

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

    private static String requireText(String value, int maxLength, String messageKey, String message) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(400, messageKey, message);
        }
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, messageKey + "_too_long", message + "（最多 " + maxLength + " 字）");
        }
        return trimmed;
    }

    private static String optionalText(String value, int maxLength, String messageKey, String message) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, messageKey, message);
        }
        return trimmed;
    }
}
