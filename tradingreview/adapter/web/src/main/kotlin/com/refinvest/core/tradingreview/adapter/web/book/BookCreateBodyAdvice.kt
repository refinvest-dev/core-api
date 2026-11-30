package com.refinvest.core.tradingreview.adapter.web.book

import com.refinvest.core.tradingreview.adapter.web.ownerquery.OwnerWriteBody
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import java.lang.reflect.Type
import org.springframework.core.MethodParameter
import org.springframework.http.HttpInputMessage
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter

@RestControllerAdvice(assignableTypes = [TradingAccountBookController::class])
class BookCreateBodyAdvice(private val proxy: ProxyBookCreateUseCase? = null) : RequestBodyAdviceAdapter() {
    override fun supports(
        parameter: MethodParameter, targetType: Type, converterType: Class<out HttpMessageConverter<*>>,
    ): Boolean = proxy != null && targetType == CreateTradingBookRequest::class.java

    override fun beforeBodyRead(
        inputMessage: HttpInputMessage, parameter: MethodParameter, targetType: Type, converterType: Class<out HttpMessageConverter<*>>,
    ): HttpInputMessage = OwnerWriteBody.read(inputMessage, fields)

    private companion object {
        val fields = setOf("displayName", "productFamily", "positionMode", "settlementAsset", "reviewTimezone")
    }
}
