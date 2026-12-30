package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.order.application.CheckoutService;
import com.eypasoft.euframe.commerce.order.application.OrderLifecycleService;
import com.eypasoft.euframe.commerce.order.application.OrderPaymentService;
import com.eypasoft.euframe.commerce.order.application.OrderQueryService;
import com.eypasoft.euframe.commerce.order.application.OrderShippingService;
import com.eypasoft.euframe.commerce.payment.application.PaymentService;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.validation.beanvalidation.MethodValidationInterceptor;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OrderControllerTest {

    private static final long BUYER_ID = 77L;

    private OrderQueryService queryService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        queryService = mock(OrderQueryService.class);
        OrderController controller = new OrderController(
                mock(CheckoutService.class),
                mock(OrderPaymentService.class),
                mock(PaymentService.class),
                mock(OrderLifecycleService.class),
                mock(OrderShippingService.class),
                queryService,
                mock(CommerceRateGuard.class));
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        ProxyFactory proxyFactory = new ProxyFactory(controller);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(new MethodValidationInterceptor(validator.getValidator()));
        mvc = MockMvcBuilders.standaloneSetup(proxyFactory.getProxy())
                .setValidator(validator)
                .setControllerAdvice(new ValidationErrorAdvice())
                .setCustomArgumentResolvers(new FixedUserResolver())
                .build();
    }

    @RestControllerAdvice
    private static final class ValidationErrorAdvice {
        @ExceptionHandler(ConstraintViolationException.class)
        ResponseEntity<Void> badRequest() {
            return ResponseEntity.badRequest().build();
        }
    }

    @Test
    void listForwardsOptionalKeywordAndStatusToQueryService() throws Exception {
        PageWindow expectedWindow = new PageWindow(1, 10);
        when(queryService.listMine(eq(BUYER_ID), eq(OrderStatus.PAID), eq("Acrylic"), eq(expectedWindow)))
                .thenReturn(PageResult.of(List.of(), expectedWindow, 0));

        mvc.perform(get("/api/v1/commerce/orders")
                        .param("page", "2")
                        .param("size", "10")
                        .param("status", "PAID")
                        .param("keyword", "Acrylic"))
                .andExpect(status().isOk());

        verify(queryService).listMine(BUYER_ID, OrderStatus.PAID, "Acrylic", expectedWindow);
    }

    @Test
    void listRejectsKeywordLongerThan80Characters() throws Exception {
        String tooLong = "a".repeat(81);

        mvc.perform(get("/api/v1/commerce/orders").param("keyword", tooLong))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(queryService);
    }

    private static final class FixedUserResolver implements HandlerMethodArgumentResolver {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return AuthenticatedUser.class.isAssignableFrom(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                      NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
            return new AuthenticatedUser() {
                @Override public Long getId() { return BUYER_ID; }
                @Override public String getUsername() { return "buyer77"; }
                @Override public String getNickname() { return "Buyer"; }
            };
        }
    }
}
