package br.com.wdc.framework.commons.convert

import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.UtcOffset
import kotlin.time.Clock

object DateUtil {

    val sysTimeZone: TimeZone by lazy {
        TimeZoneContext.System.currentTimeZone()
    }

    val sysUtcOffset: UtcOffset by lazy {
        sysTimeZone.offsetAt(Clock.System.now())
    }
}
