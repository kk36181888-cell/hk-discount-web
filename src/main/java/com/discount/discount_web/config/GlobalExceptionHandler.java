package com.discount.discount_web.config;

import com.discount.discount_web.service.ErrorAlertService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

/**
 * 全局異常攔截：記錄未處理嘅 5xx 錯誤並透過 ErrorAlertService（如有設定 ALERT_WEBHOOK_URL）發送告警。
 * 既有 HTTP 狀態異常（如 404/400/405 ErrorResponse）原樣拋出交由 Spring 預設處理。
 */
@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ErrorAlertService errorAlertService;

    public GlobalExceptionHandler(ErrorAlertService errorAlertService) {
        this.errorAlertService = errorAlertService;
    }

    @ExceptionHandler(Exception.class)
    public ModelAndView handleUnexpected(Exception ex, HttpServletRequest request) throws Exception {
        if (ex instanceof ErrorResponse errorResponse && errorResponse.getStatusCode().is4xxClientError()) {
            throw ex;
        }
        String path = request.getRequestURI();
        log.error("未處理異常 [{} {}]: {}", request.getMethod(), path, ex.getMessage(), ex);
        errorAlertService.notifyError(
                "http500:" + path + ":" + ex.getClass().getSimpleName(),
                request.getMethod() + " " + path + " -> " + ex.getClass().getSimpleName() + ": " + ex.getMessage()
        );
        ModelAndView mav = new ModelAndView("error");
        mav.setStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        mav.addObject("status", 500);
        return mav;
    }
}
