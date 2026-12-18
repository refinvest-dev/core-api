package com.refinvest

import com.refinvest.core.backtest.adapter.out.compute.ComputeDispatchScheduler
import com.refinvest.core.backtest.port.inbound.dispatch.DispatchPendingBacktestsUseCase
import com.refinvest.core.backtest.port.inbound.dispatch.PollSubmittedBacktestsUseCase
import com.refinvest.core.tradingreview.adapter.compute.TradingNormalizationDispatchScheduler
import com.refinvest.core.tradingreview.port.inbound.normalization.acknowledge.AcknowledgeTradingNormalizationResultUseCase
import com.refinvest.core.tradingreview.port.inbound.normalization.cleanup.CleanupTradingNormalizationStagingUseCase
import com.refinvest.core.tradingreview.port.inbound.normalization.dispatch.DispatchTradingNormalizationUseCase
import com.refinvest.core.tradingreview.port.inbound.normalization.poll.PollTradingNormalizationUseCase
import com.refinvest.core.tradingreview.port.inbound.normalization.receive.ReceiveTradingNormalizationResultUseCase
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.io.FileSystemResource
import java.util.function.Supplier
import kotlin.test.assertEquals

class TradingNormalizationSchedulerSelectionTest {
    @Test
    fun `compute alone selects both schedulers unless normalization is switched off`() {
        for (selected in listOf(null, "true")) {
            assertSchedulers(normalization = 1, backtest = 1,
                "REFINVEST_COMPUTE_ENABLED" to "true", "REFINVEST_TRADING_NORMALIZATION_SCHEDULER_ENABLED" to selected)
        }
    }

    @Test
    fun `switching normalization off keeps the backtest scheduler`() {
        assertSchedulers(normalization = 0, backtest = 1,
            "REFINVEST_COMPUTE_ENABLED" to "true", "REFINVEST_TRADING_NORMALIZATION_SCHEDULER_ENABLED" to "false")
        assertSchedulers(normalization = 0, backtest = 1,
            "REFINVEST_COMPUTE_ENABLED" to "true", "refinvest.trading-review.normalization.scheduler-enabled" to "false")
    }

    @Test
    fun `the normalization switch cannot select a scheduler while compute is off`() {
        for (compute in listOf(null, "false")) {
            assertSchedulers(normalization = 0, backtest = 0,
                "REFINVEST_COMPUTE_ENABLED" to compute, "REFINVEST_TRADING_NORMALIZATION_SCHEDULER_ENABLED" to "true")
        }
    }

    // Uses the executable's application.yaml so that the environment variable mapping is covered too.
    private fun assertSchedulers(normalization: Int, backtest: Int, vararg properties: Pair<String, String?>) {
        AnnotationConfigApplicationContext().use { context ->
            val sources = context.environment.propertySources
            sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)
            sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME)
            sources.addFirst(MapPropertySource("selected",
                properties.mapNotNull { (name, value) -> value?.let { name to (it as Any) } }.toMap()))
            YamlPropertySourceLoader().load("executable", FileSystemResource("src/main/resources/application.yaml"))
                .forEach { sources.addLast(it) }

            context.stub<DispatchTradingNormalizationUseCase>()
            context.stub<PollTradingNormalizationUseCase>()
            context.stub<ReceiveTradingNormalizationResultUseCase>()
            context.stub<AcknowledgeTradingNormalizationResultUseCase>()
            context.stub<CleanupTradingNormalizationStagingUseCase>()
            context.stub<DispatchPendingBacktestsUseCase>()
            context.stub<PollSubmittedBacktestsUseCase>()
            context.register(TradingNormalizationDispatchScheduler::class.java, ComputeDispatchScheduler::class.java)
            context.refresh()

            val label = properties.toList().toString()
            assertEquals(normalization,
                context.getBeansOfType(TradingNormalizationDispatchScheduler::class.java).size, label)
            assertEquals(backtest, context.getBeansOfType(ComputeDispatchScheduler::class.java).size, label)
        }
    }

    private inline fun <reified T : Any> AnnotationConfigApplicationContext.stub() =
        registerBean(T::class.java.name, T::class.java, Supplier { mock(T::class.java) })
}
