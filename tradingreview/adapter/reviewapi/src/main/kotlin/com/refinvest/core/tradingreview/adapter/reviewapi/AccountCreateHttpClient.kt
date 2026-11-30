package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateCall
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.account.create.AccountCreateGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.http.HttpRequest.BodyPublishers
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import tools.jackson.core.json.JsonFactory

class AccountCreateHttpClient(options: OwnerMetadataHttpOptions) : AccountCreateGateway, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<AccountCreateResult>(options, AccountCreateResult::Failure)
    private val decoder = AccountCreateResponseDecoder()
    private val json = JsonFactory.builder().build()

    override fun create(request: AccountCreateGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): AccountCreateCall {
        if (request.venue != "BINANCE" || request.displayName.length !in 1..100 || '\u0000' in request.displayName ||
            !Charsets.UTF_8.newEncoder().canEncode(request.displayName) || !keyPattern.matches(request.idempotencyKey)) {
            return AccountCreateCall.completed(AccountCreateResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val output = ByteArrayOutputStream()
        json.createGenerator(output).use { writer ->
            writer.writeStartObject()
            writer.writeStringProperty("venue", request.venue)
            writer.writeStringProperty("displayName", request.displayName)
            writer.writeEndObject()
        }
        val body = output.toByteArray()
        val subscribed = AtomicBoolean()
        // A network error never supplies a second command body, even if the JDK
        // attempts to subscribe again. Redirects/auth challenges are disabled.
        val publisher = BodyPublishers.ofInputStream {
            if (subscribed.compareAndSet(false, true)) ByteArrayInputStream(body) else null
        }
        val call = transport.read(
            "/internal/trading-review/v1/accounts", request.traceParent, request.traceState,
            delegation, budget, AccountCreateResponseDecoder.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = { builder ->
                builder.header("Idempotency-Key", request.idempotencyKey)
                    .header("Content-Type", "application/json")
                    .POST(publisher)
            },
        ) { status, data, trace, cancelled -> decoder.decode(status, data, trace, cancelled) }
        return AccountCreateCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    private companion object {
        val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
    }
}
