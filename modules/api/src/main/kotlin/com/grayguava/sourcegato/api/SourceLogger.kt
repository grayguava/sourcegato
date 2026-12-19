package com.grayguava.sourcegato.api

/** Where sourcegato's diagnostics go; the host app decides what to do with them. */
public interface SourceLogger {
    public fun d(tag: String, message: String)

    public fun w(tag: String, message: String, throwable: Throwable? = null)

    public fun e(tag: String, message: String, throwable: Throwable? = null)

    public companion object {
        /** Drops everything. */
        public val None: SourceLogger = object : SourceLogger {
            override fun d(tag: String, message: String) = Unit

            override fun w(tag: String, message: String, throwable: Throwable?) = Unit

            override fun e(tag: String, message: String, throwable: Throwable?) = Unit
        }
    }
}
