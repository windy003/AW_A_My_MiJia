package com.mymijia.phone.data

import android.content.Context
import com.mymijia.phone.R
import miwu.miot.exception.MiotBusinessException

fun bulbErrorText(context: Context, error: Throwable?): String = when {
    error == null -> context.getString(R.string.error_unknown)
    error is NotLoggedInException -> context.getString(R.string.error_login_expired)
    error is NotBoundException -> context.getString(R.string.error_not_bound)
    error.needsVerification() -> context.getString(R.string.error_need_verification)
    error.isAuthFailure() -> context.getString(R.string.error_login_expired)
    error.isNetworkFailure() -> context.getString(R.string.error_network)
    else -> error.causes().firstNotNullOfOrNull { cause ->
        (cause as? MiotBusinessException)?.let { context.getString(R.string.error_business, it.code) }
    } ?: context.getString(R.string.error_unknown)
}
