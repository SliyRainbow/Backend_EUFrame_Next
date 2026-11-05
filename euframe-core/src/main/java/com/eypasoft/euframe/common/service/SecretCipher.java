package com.eypasoft.euframe.common.service;

import java.util.Map;

/**
 * 敏感数据的应用层加密：配置主密钥下的 AES-256-GCM，与后台录入的各种凭据同一套。
 *
 * <p>{@code purpose} 作为附加认证数据：一段密文只能在它被加密时的用途下解开，
 * 抄到别的记录上解不开（比如把 A 店的收款账号密文贴到 B 店那一行）。</p>
 *
 * <p>换主密钥时（配了上一把密钥，{@link #rotationConfigured}），存了密文的各处要在启动时用新密钥重新加密，
 * 否则摘掉旧密钥之后就再也解不开。</p>
 */
public interface SecretCipher {

    /** 空的 {@code secrets} 加密成空串。 */
    String encrypt(String purpose, Map<String, String> secrets);

    /** 空串解成空 Map；用途不对、密钥不对、密文被改过都会失败，绝不返回半截数据。 */
    Map<String, String> decrypt(String purpose, String encrypted);

    /** 正在轮换主密钥：存了密文的各处应当在启动时重新加密。 */
    boolean rotationConfigured();

    /** Authenticate with the current key, returning unchanged ciphertext when already current. */
    String reencryptIfRequired(String purpose, String encrypted);
}
