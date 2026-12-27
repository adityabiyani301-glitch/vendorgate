package com.vendorgate.web;

import com.vendorgate.docs.Limits;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the files of many people at the same moment from filling the memory. Whoever finds no room waits for a while, and
 * is then asked to try again.
 */
final class Room {
    interface Work<T> {
        T run() throws IOException;
    }

    private static final int SECONDS = 90;
    /** So many may wait in any case. A small server makes one report after the other, and each takes about a second. */
    private static final int WAITING = 30;
    private static final long HEAP_MB = Runtime.getRuntime().maxMemory() >> 20;

    /** For files that are being received or shown, in MB. */
    static final Room FILES = new Room((int) Math.max(64, HEAP_MB * 3 / 10));
    /** A report holds the pictures of all its pages until it is complete. */
    static final Room REPORTS = new Room((int) Math.clamp(HEAP_MB / 150, 1, 6));
    /** Requests that send something. Each of them needs memory for as long as its sender takes, and that can be long. */
    static final Room SENDING = new Room((int) Math.max(40, HEAP_MB / 4));

    private final int size;
    private final Semaphore free;

    private Room(int size) {
        this.size = size;
        this.free = new Semaphore(size, true);
    }

    /** One place. */
    <T> T with(Work<T> work) throws IOException {
        return hold(1, work);
    }

    <T> T withBytes(long bytes, Work<T> work) throws IOException {
        return hold((int) Math.min(size, 1 + (bytes >> 20)), work);
    }

    private <T> T hold(int places, Work<T> work) throws IOException {
        if (!enter(places)) throw new Limits.Busy();
        try {
            return work.run();
        } finally {
            free.release(places);
        }
    }

    private boolean enter(int places) {
        // So many are waiting that this one would only make it worse. Everybody who waits needs memory as well.
        if (free.getQueueLength() >= Math.max(size, WAITING)) return false;
        try {
            return free.tryAcquire(places, SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** @return false when there was no place. Otherwise leave has to be called at the end. */
    boolean enter() {
        return enter(1);
    }

    void leave() {
        free.release();
    }
}
