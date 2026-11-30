package com.refinvest.core.tradingreview.adapter.web.account

import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.adapter.web.ownerquery.OwnerWriteBody
import java.lang.reflect.Type
import org.springframework.core.MethodParameter
import org.springframework.http.HttpInputMessage
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter

@RestControllerAdvice(assignableTypes = [TradingAccountController::class])
class AccountCreateBodyAdvice(private val proxy: ProxyAccountCreateUseCase? = null) : RequestBodyAdviceAdapter() {
    override fun supports(
        parameter: MethodParameter, targetType: Type, converterType: Class<out HttpMessageConverter<*>>,
    ): Boolean = proxy != null && targetType == CreateTradingAccountRequest::class.java

    override fun beforeBodyRead(
        inputMessage: HttpInputMessage, parameter: MethodParameter, targetType: Type, converterType: Class<out HttpMessageConverter<*>>,
    ): HttpInputMessage {
        return OwnerWriteBody.read(inputMessage, fields)
    }

    private companion object {
        val fields = setOf("venue", "displayName")
    }
}
