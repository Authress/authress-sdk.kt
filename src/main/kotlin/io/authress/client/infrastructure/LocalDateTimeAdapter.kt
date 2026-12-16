package io.authress.client.infrastructure

import com.squareup.moshi.FromJson
import com.squareup.moshi.ToJson
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class LocalDateTimeAdapter {
    @ToJson
    fun toJson(value: LocalDateTime): String {
        return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(value)
    }

    @FromJson
    fun fromJson(value: String): LocalDateTime {
        // The API returns UTC date-times with a trailing Z, which ISO_LOCAL_DATE_TIME rejects
        return LocalDateTime.parse(value, DateTimeFormatter.ISO_DATE_TIME)
    }

}