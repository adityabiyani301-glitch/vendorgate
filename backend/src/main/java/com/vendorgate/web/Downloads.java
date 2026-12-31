package com.vendorgate.web;

import com.vendorgate.docs.Limits;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * The large downloads with test files. Drawing hundreds of papers takes up to a minute, and several on a small server. So
 * each download is made once and then kept. Online they are there from the beginning, because practice.sh makes them.
 */
@Component
class Downloads {
    interface Maker {
        void write(OutputStream out) throws IOException;
    }

    private final Path practised;
    private final Map<String, Path> ready = new ConcurrentHashMap<>();
    private final ReentrantLock making = new ReentrantLock();

    Downloads() {
        this(Path.of("practised"));
    }

    Downloads(Path practised) {
        this.practised = practised;
    }

    /** @param name the name of its file, without ".zip" */
    Resource get(String name, Maker maker) throws IOException {
        Path before = practised.resolve(name + ".zip");
        if (Files.exists(before)) return new FileSystemResource(before);
        Path there = ready.get(name);
        if (there != null && Files.exists(there)) return new FileSystemResource(there);
        try {
            if (!making.tryLock(5, TimeUnit.MINUTES)) throw new Limits.Busy();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Limits.Busy();
        }
        try {
            there = ready.get(name); // somebody else asked for the same one a moment earlier
            if (there == null || !Files.exists(there)) {
                there = make(maker);
                ready.put(name, there);
            }
            return new FileSystemResource(there);
        } finally {
            making.unlock();
        }
    }

    private static Path make(Maker maker) throws IOException {
        Path file = Files.createTempFile("vendorgate-", ".zip");
        boolean done = false;
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file))) {
            maker.write(out);
            done = true;
        } finally {
            if (!done) Files.deleteIfExists(file);
        }
        file.toFile().deleteOnExit();
        return file;
    }
}
