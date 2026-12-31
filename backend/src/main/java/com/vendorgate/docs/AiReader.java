package com.vendorgate.docs;

import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.Look;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Reads documents by looking at them. It only reports what is on the page and never decides anything. */
public interface AiReader {
    boolean available();

    String name();

    List<DocRead> read(String fileName, byte[] pdf) throws Unavailable;

    /** The same file read by another model than the one that read it first. Empty when there is no other one. */
    default List<DocRead> readAgain(String fileName, byte[] pdf, String firstReader) throws Unavailable {
        return List.of();
    }

    /**
     * One page without the others. Beside other papers, AI sometimes sees the number that it expects instead of the one
     * that is there. Empty when this reader cannot do that.
     */
    default List<DocRead> readAlone(String fileName, byte[] pdf, int page) throws Unavailable {
        return List.of();
    }

    /**
     * Where the signature ("signed") and the stamp ("stamped") are on a form whose layout we do not know: top, left,
     * bottom and right as parts of the page, from 0 to 1. A mark that is not on the page is left out.
     */
    default Map<String, double[]> findMarks(byte[] pdf, int page) throws Unavailable {
        throw new Unavailable("This reader cannot point at marks");
    }

    /** Every detail on every page, also the ones nobody asked for, and where each of them is. Empty when this reader cannot do that. */
    default Look inspect(String fileName, byte[] pdf, int pages) throws Unavailable {
        return new Look(fileName, List.of(), List.of(), name());
    }

    /** @param notNeeded is done as soon as nobody wants the answer any more. Then nobody is asked for it either */
    default Look inspect(String fileName, byte[] pdf, int pages, CompletableFuture<?> notNeeded) throws Unavailable {
        return inspect(fileName, pdf, pages);
    }

    /** True for a sample whose answers are delivered with the app. It can be read without a key. */
    default boolean knows(byte[] pdf) {
        return false;
    }

    /** The AI could not be used: no key, daily limit reached, or the service failed. */
    class Unavailable extends Exception {
        public Unavailable(String message) {
            super(message);
        }
    }
}
