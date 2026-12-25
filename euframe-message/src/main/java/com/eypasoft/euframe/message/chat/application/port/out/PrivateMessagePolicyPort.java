package com.eypasoft.euframe.message.chat.application.port.out;

/**
 * 私信送达策略端口：校验接收方隐私权限（如陌生人私信策略）与双方拉黑状态。
 *
 * <p>默认实现放行全部已激活账户；由宿主装配层结合用户关系与隐私设置注入具体策略。</p>
 */
public interface PrivateMessagePolicyPort {

    PrivateMessagePolicyPort ALLOW_ALL = (senderId, receiverId) -> { };

    /**
     * 校验发送方是否允许向接收方发送私信；不允许时直接抛出 {@link com.eypasoft.euframe.common.exception.BusinessException}。
     */
    void checkAllowed(long senderId, long receiverId);
}
