package com.refinvest.core.tradingreview.adapter.web.ledgerrevision

import org.springframework.context.annotation.Condition
import org.springframework.context.annotation.ConditionContext
import org.springframework.core.type.AnnotatedTypeMetadata

/** What the two reads share exists only while at least one of them is selected. */
class LedgerRevisionProxySelected : Condition {
    override fun matches(context: ConditionContext, metadata: AnnotatedTypeMetadata): Boolean =
        LedgerRevisionProxyRoute.entries.any { it.isSelected(context.environment) }
}
