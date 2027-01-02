package br.com.wdc.framework.domain.projection

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * The sentinel of a `java.time` day, for the entities of a server: what its mappings read one as (`addDay` of
 * `framework-jooq`). [ProjectionValues.localDate] is kotlinx-datetime's, which every target has.
 */
val ProjectionValues.javaLocalDate: LocalDate get() = LocalDate.EPOCH

/** As [javaLocalDate], for a wall-clock time (`addLdt`). */
val ProjectionValues.javaLocalDateTime: LocalDateTime get() = EPOCH_TIME

/** As [javaLocalDate], for a time of day (`addTim`). */
val ProjectionValues.javaLocalTime: LocalTime get() = LocalTime.MIDNIGHT

private val EPOCH_TIME: LocalDateTime = LocalDate.EPOCH.atStartOfDay()
