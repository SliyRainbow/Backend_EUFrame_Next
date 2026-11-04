package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.MailDeliveryException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.SystemMailSender;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 后台「发送测试邮件」：用已保存的设置真的发一封，发不出去时说明卡在哪一步。
 *
 * <p>发送失败是测试的正常结果，不是接口错误：返回 {@link Result} 让后台就地展示原因与服务器原话。</p>
 */
@Service
public class MailTestService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final SystemMailSender mail;
    private final RuntimeSettingsProvider settings;
    private final ZoneId zone;

    public MailTestService(SystemMailSender mail, RuntimeSettingsProvider settings,
                           @Value("${app.business-time-zone:Asia/Shanghai}") String zone) {
        this.mail = mail;
        this.settings = settings;
        this.zone = ZoneId.of(zone);
    }

    public Result sendTest(String recipient) {
        String to = recipient == null ? "" : recipient.trim();
        if (!MailSettings.isAddress(to)) throw new BusinessException("收件地址格式不正确");
        String site = settings.siteName();
        try {
            mail.send(new SystemMailSender.SystemMail(to, "测试邮件",
                    "这是一封来自" + site + "的测试邮件。收到它，说明后台的邮件设置可以正常发信。\n\n"
                            + "发送时间：" + TIME.format(ZonedDateTime.now(zone))));
            return new Result(true, null, "");
        } catch (MailDeliveryException failure) {
            return new Result(false, failure.failure(), failure.getMessage());
        }
    }

    /**
     * @param failure 卡在哪一步；发出去了为 null
     * @param detail  邮件服务器或客户端的原话，便于对照排查
     */
    public record Result(boolean delivered, MailDeliveryException.Failure failure, String detail) { }
}
