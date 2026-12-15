package com.ghadd.core.data

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Read-only memory map of the whole file. The map stays valid after the channel is closed. */
internal fun FileChannel.mapReadOnly(): ByteBuffer = map(FileChannel.MapMode.READ_ONLY, 0, size())
