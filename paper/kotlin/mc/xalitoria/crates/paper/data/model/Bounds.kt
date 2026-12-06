package mc.xalitoria.crates.paper.data.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialInfo

/** Inclusive integer bounds for a configuration property; read by both [Validation] and the web editor schema builder. */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
annotation class Within(val min: Long = Long.MIN_VALUE, val max: Long = Long.MAX_VALUE)

/** Inclusive decimal bounds for a configuration property; read by both [Validation] and the web editor schema builder. */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
annotation class WithinRange(val min: Double = Double.NEGATIVE_INFINITY, val max: Double = Double.POSITIVE_INFINITY)
