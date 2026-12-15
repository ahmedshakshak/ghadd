package com.ghadd.feature.vpn

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * The VPN's TUN interface as a [PacketDevice]. [read] sleeps in `poll()` until a packet arrives
 * or [wake] is called, so an idle tunnel costs no CPU. A pipe wakes the reader, because closing
 * a file descriptor does not interrupt a thread blocked on it.
 */
internal class TunDevice(
    private val tun: ParcelFileDescriptor,
) : PacketDevice {
    // Streams made from a FileDescriptor do not own it; only tun.close() closes it.
    private val input = FileInputStream(tun.fileDescriptor)
    private val output = FileOutputStream(tun.fileDescriptor)
    private val wakeRead: FileDescriptor
    private val wakeWrite: FileDescriptor

    @Volatile private var stopping = false

    init {
        val pipe = Os.pipe()
        wakeRead = pipe[0]
        wakeWrite = pipe[1]
    }

    override fun read(buffer: ByteArray): Int {
        val tunPoll = StructPollfd().apply { fd = tun.fileDescriptor }
        val wakePoll = StructPollfd().apply { fd = wakeRead }
        tunPoll.events = OsConstants.POLLIN.toShort()
        wakePoll.events = OsConstants.POLLIN.toShort()
        while (!stopping) {
            tunPoll.revents = 0
            wakePoll.revents = 0
            try {
                Os.poll(arrayOf(tunPoll, wakePoll), -1)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue
                throw IOException(e)
            }
            if (wakePoll.revents.toInt() != 0) return -1
            val events = tunPoll.revents.toInt()
            if (events and OsConstants.POLLIN != 0) return input.read(buffer)
            if (events and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL) != 0) return -1
        }
        return -1
    }

    override fun write(packet: ByteArray) {
        output.write(packet)
    }

    /** Makes a blocked [read] return -1. Closing the pipe's write end raises POLLHUP on its read end. */
    fun wake() {
        stopping = true
        closeQuietly(wakeWrite)
    }

    /** Closes the tunnel. Call once the reader has returned. */
    fun close() {
        try {
            tun.close()
        } catch (_: IOException) {
        }
        closeQuietly(wakeRead)
    }

    private fun closeQuietly(fd: FileDescriptor) {
        try {
            Os.close(fd)
        } catch (_: ErrnoException) {
        }
    }
}
