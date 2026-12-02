package com.xingclass.app.domain.model

/** Result of checking a persisted data-source session. */
enum class SessionStatus {
    VALID,

    INVALID,

    /** Server answered but the response could not be interpreted (e.g. "参数为空"). */
    UNKNOWN,

    ABSENT,
}
