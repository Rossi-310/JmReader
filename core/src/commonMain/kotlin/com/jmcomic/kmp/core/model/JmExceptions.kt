package com.jmcomic.kmp.core.model

open class JmException(
    message: String,
    cause: Throwable? = null,
    val httpCode: Int? = null,
) : RuntimeException(message, cause)

class JmAuthExpiredException(
    message: String = "未登录或登录状态已失效",
    cause: Throwable? = null,
) : JmException(message, cause, httpCode = 401)

class JmAlbumMissingException(
    val jmId: String,
    message: String = "请求的本子或章节不存在: JM$jmId",
) : JmException(message, httpCode = 404)

class JmRetryExhaustedException(
    val urlOrPath: String,
    val triedDomains: List<String>,
    message: String,
    cause: Throwable? = null,
) : JmException(message, cause)
