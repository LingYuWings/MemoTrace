package com.lingyuwings.memotrace.ui

import android.content.res.Resources
import com.lingyuwings.memotrace.R

internal fun Resources.formatStayDuration(minutes: Long): String = when {
    minutes < 1 -> getString(R.string.stay_under_minute)
    minutes < 60 -> getString(R.string.stay_minutes, minutes)
    minutes % 60 == 0L -> getString(R.string.stay_hours, minutes / 60)
    else -> getString(R.string.stay_hours_minutes, minutes / 60, minutes % 60)
}

internal fun Resources.formatRouteDuration(seconds: Int): String =
    formatStayDuration(((seconds + 30L) / 60).coerceAtLeast(1))

internal fun Resources.formatRouteDistance(meters: Int): String = when {
    meters < 1_000 -> getString(R.string.route_meters, meters.coerceAtLeast(1))
    else -> getString(R.string.route_kilometers, meters / 1_000.0)
}
