package com.refinvest.core.tradingreview.adapter.web.analysis

import org.springframework.context.annotation.Condition
import org.springframework.context.annotation.ConditionContext
import org.springframework.core.type.AnnotatedTypeMetadata

/** What the operations share exists only while at least one of them is selected. */
class AnalysisProxySelected : Condition {
    override fun matches(context: ConditionContext, metadata: AnnotatedTypeMetadata): Boolean =
        AnalysisProxyRoute.entries.any { it.isSelected(context.environment) }
}
