package com.eypasoft.euframe.user.identity.application.port.out;

import java.util.Optional;

/** 账号的密码与邮箱：找回密码、更换邮箱读写它们，不碰账号的其余资料。 */
public interface AccountCredentialStore {

    /** 按邮箱（不分大小写）找状态正常的账号；封禁账号与系统占位账号都当作没有 */
    Optional<Account> findActiveByEmail(String email);

    Optional<Account> findById(long userId);

    /** 锁住这一行再读：换邮箱在同一事务里核对密码、写入新邮箱 */
    Optional<Account> lockById(long userId);

    boolean emailTaken(String email);

    /** 换上新密码的摘要，并把令牌版本加一：之前的登录会话在下次刷新时失效 */
    void replacePassword(long userId, String passwordHash);

    /** @return false 表示这个邮箱刚被别的账号占用（唯一约束），什么也没改 */
    boolean replaceEmail(long userId, String email);

    /** @param active 状态正常（能登录）的真人账号 */
    record Account(long id, String username, String email, String passwordHash, boolean active) { }
}
