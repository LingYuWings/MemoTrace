package com.lingyuwings.memotrace.trip

internal fun normalizeTripTitle(input: String): String? =
    input.trim().takeIf(String::isNotEmpty)
