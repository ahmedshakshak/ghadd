package com.ghadd.core.blocklist

/** Thrown when a `.ghbl` file or a manifest breaks the format contract. */
class GhblFormatException(
    message: String,
) : RuntimeException(message)
