package com.eypasoft.euframe.system.application.port.in;

import com.eypasoft.euframe.common.service.MailDeliveryException;

/**
 * 后台发信连通性测试入站契约。
 */
public interface SendMailTestUseCase {

    Result sendTest(String recipient);

    record Result(boolean delivered, MailDeliveryException.Failure failure, String detail) { }
}
