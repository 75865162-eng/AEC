package com.aec.amazon.adv.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.aec.common.mvc.BizException;
import com.aec.common.result.Result;

/**
 * amazon-adv 服务专用的全局异常处理器。
 *
 * 背景：启动类 AmazonAdvApplication 的 @ComponentScan 排除了 com.aec.common.mvc
 * （避开与自有 WebMvcConfig/PublicAPIConfiguration 的同名 bean 冲突），导致 common 模块的
 * GlobalExceptionHandler 未被加载。批量中心抛出的业务异常（BaseException extends BizException）
 * 无人捕获，穿透成 Spring 默认 HTTP 500，错误体无 msg 字段，前端静默无提示。
 *
 * 本处理器位于 adv 自有包内，可被扫描加载，将业务异常转成带中文 msg 的 Result，
 * 前端 request 拦截器即可通过 res.msg 弹出提示。
 */
@RestControllerAdvice
public class AdvGlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AdvGlobalExceptionHandler.class);

    /** 业务异常（含批量中心的 BaseException）：返回带 msg 的正常 Result，HTTP 200 */
    @ExceptionHandler(BizException.class)
    public <T> Result<T> handleBizException(BizException e) {
        log.warn("业务异常: {}", e.getMessage());
        return Result.failed(e.getMessage());
    }

    /** 其它未预期异常：同样转成带 msg 的 Result，避免默认 500 静默 */
    @ExceptionHandler(Exception.class)
    public <T> Result<T> handleException(Exception e) {
        log.error("系统异常", e);
        String msg = e.getMessage() == null ? "系统异常" : e.getMessage();
        return Result.failed(msg);
    }
}
