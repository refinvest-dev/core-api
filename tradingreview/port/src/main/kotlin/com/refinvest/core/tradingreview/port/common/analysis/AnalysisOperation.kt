package com.refinvest.core.tradingreview.port.common.analysis

/** The analysis operations Go owns (ADR-102·106·107·108). Each one is selected, delegated and granted on its own. */
enum class AnalysisOperation {
    ADMIT, RUN_READ, RUNS_LIST, REVIEW_READ, METRIC_READ, METRIC_PAIRS_LIST, REVIEW_UNITS_LIST, REVIEW_UNIT_READ,
    REVIEW_UNIT_EVIDENCE_READ,
}
