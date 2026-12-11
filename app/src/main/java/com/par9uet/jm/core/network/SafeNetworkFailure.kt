package com.par9uet.jm.core.network

/** A failure carrying local text and protocol codes suitable for UI and ordinary logs. */
internal interface SafeNetworkFailure {
    val publicDescription: String
    val statusCode: Int?
}
