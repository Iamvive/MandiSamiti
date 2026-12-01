package com.appwork.mandisamiti.ui.slip

/** Header fields of an edit form as loaded for a saved entry whose lot detail could not be read. */
internal data class UnparsedHeader(val commission: String, val labour: String, val advance: String) {
    fun sameRates(commissionNow: String, labourNow: String) = commission == commissionNow && labour == labourNow
}

/** The new village and loan-cut header, followed by everything else the saved remarks held. */
internal fun headerOverLedgerRemarks(built: String?, saved: String?): String? {
    val header = built.orEmpty().substringBefore("DATA: ")
    val rest = saved.orEmpty()
        .replaceFirst(Regex("गाँव: [^|]*(\\| *|$)"), "")
        .replaceFirst(Regex("उधार कटौती: [^|]*(\\| *|$)"), "")
    return (header + rest).trim().removeSuffix("|").trim().ifBlank { null }
}
