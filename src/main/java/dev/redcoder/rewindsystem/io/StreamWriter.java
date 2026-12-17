package dev.redcoder.rewindsystem.io;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

/** Gzip file that is filled from a queue (records are built on the main thread, written async). */
public final class StreamWriter {
    private final OutputStream out;
    private final Queue<byte[]> queue = new ConcurrentLinkedQueue<>();
    private final Logger log;
    private boolean closed;

    public StreamWriter(File file, Logger log) throws IOException {
        this.log = log;
        this.out = new GZIPOutputStream(new BufferedOutputStream(new FileOutputStream(file), 1 << 16), 1 << 16, true);
    }

    public void enqueue(byte[] record) {
        queue.add(record);
    }

    public synchronized void drain() {
        if (closed) return;
        try {
            byte[] b;
            boolean any = false;
            while ((b = queue.poll()) != null) {
                out.write(b);
                any = true;
            }
            if (any) out.flush();
        } catch (IOException e) {
            log.warning("Could not write recording data: " + e.getMessage());
        }
    }

    public synchronized void close() {
        if (closed) return;
        drain();
        closed = true;
        try {
            out.close();
        } catch (IOException e) {
            log.warning("Could not close recording file: " + e.getMessage());
        }
    }
}
