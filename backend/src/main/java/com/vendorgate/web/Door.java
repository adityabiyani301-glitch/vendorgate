package com.vendorgate.web;

import jakarta.servlet.ServletException;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.catalina.Engine;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;
import org.apache.coyote.AbstractProtocol;
import org.apache.coyote.ActionCode;
import org.apache.coyote.InputBuffer;
import org.apache.coyote.Processor;
import org.apache.tomcat.util.net.AbstractEndpoint;
import org.apache.tomcat.util.net.ApplicationBufferHandler;
import org.apache.tomcat.util.net.NioEndpoint.NioSocketWrapper;
import org.apache.tomcat.util.net.SocketWrapperBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

/**
 * Stands right behind the network. Whoever opens thousands of connections and sends one letter every now and then pays
 * nothing for it, but each of them takes memory here, and a place that somebody else is waiting for. So there are only as
 * many as the memory can hold, and the ones that are far too slow are let go.
 */
@Component
class Door extends ValveBase implements WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory> {
    private static final Logger log = LoggerFactory.getLogger(Door.class);
    private static final long SECOND = 1_000_000_000L;
    /** Each of them can take 110 KB. This way all of them together never need more than half of the memory. */
    private static final int MOST = (int) Math.clamp((Runtime.getRuntime().maxMemory() >> 20) * 4, 800, 8000);
    /** Everybody may be slow for this long, or for a much shorter time when many others are here. */
    private static final long PATIENCE = 30 * SECOND, PATIENCE_IN_A_CROWD = 4 * SECOND;
    private static volatile boolean crowded;
    /** A phone with a very bad connection is still faster than this, in bytes per second. */
    private static final int SLOWEST = 2048;
    /** For whoever still sends when the answer is ready. If the connection was closed at once, the answer would be lost. */
    private static final long GOODBYE = 5 * SECOND;

    Door() {
        super(true);
    }

    @Override
    public void customize(ConfigurableTomcatWebServerFactory server) {
        server.addEngineValves(this);
        server.addProtocolHandlerCustomizers(p -> {
            if (p instanceof AbstractProtocol<?> all) all.setMaxConnections(MOST);
        });
    }

    private static long patience() {
        return crowded ? PATIENCE_IN_A_CROWD : PATIENCE;
    }

    /** @param waited the time that was spent on nothing but waiting for the other side */
    static void tooSlow(long bytes, long waited) throws IOException {
        if (waited > patience() && bytes / (waited / SECOND) < SLOWEST) throw new IOException("The connection is too slow");
    }

    @Override
    public void invoke(Request q, Response s) throws IOException, ServletException {
        org.apache.coyote.Request raw = q.getCoyoteRequest();
        boolean sends = raw.getContentLengthLong() > 0 || raw.getHeader("Transfer-Encoding") != null;
        if (!sends) {
            getNext().invoke(q, s);
            return;
        }
        InputBuffer before = raw.getInputBuffer();
        raw.setInputBuffer(new Steady(before));
        try {
            getNext().invoke(q, s);
            s.flushBuffer();
            goodbye(raw);
        } finally {
            raw.setInputBuffer(before);
        }
    }

    /** Something was refused before all of it had arrived. The server would go on listening to the rest for as long as it takes. */
    private static void goodbye(org.apache.coyote.Request q) {
        long until = System.nanoTime() + GOODBYE;
        try {
            Nowhere nowhere = new Nowhere();
            while (!crowded && q.getErrorException() == null && System.nanoTime() < until) if (q.doRead(nowhere) < 0) return;
        } catch (IOException e) {
            // The other side has gone, or was too slow.
        }
        q.action(ActionCode.DISABLE_SWALLOW_INPUT, null);
    }

    /** Everything that comes in goes through one of these. */
    private static final class Steady implements InputBuffer {
        private final InputBuffer real;
        private long bytes, waited;

        Steady(InputBuffer real) {
            this.real = real;
        }

        @Override
        public int doRead(ApplicationBufferHandler to) throws IOException {
            long asked = System.nanoTime();
            int n = real.doRead(to);
            waited += System.nanoTime() - asked;
            if (n > 0) {
                bytes += n;
                tooSlow(bytes, waited);
            }
            return n;
        }

        @Override
        public int available() {
            return real.available();
        }
    }

    private static final class Nowhere implements ApplicationBufferHandler {
        private ByteBuffer last = EMPTY_BUFFER;

        @Override
        public void setByteBuffer(ByteBuffer b) {
            last = b;
        }

        @Override
        public ByteBuffer getByteBuffer() {
            return last;
        }

        @Override
        public void expand(int size) {}
    }

    // ------------------------------------------------ those who never finish asking

    /**
     * Comes by every two seconds. What somebody wants fits into a few lines, and nobody needs half a minute to send them.
     * In a crowd it also closes the connections that are only kept open for later. A browser opens a new one by itself.
     */
    @Override
    public void backgroundProcess() {
        if (!(getContainer() instanceof Engine engine)) return;
        List<SocketWrapperBase<?>> all = new ArrayList<>();
        for (Connector c : engine.getService().findConnectors()) if (c.getProtocolHandler() instanceof AbstractProtocol<?> p) all.addAll(connections(p).getConnections());
        crowded = all.size() > MOST * 0.6;
        long now = System.nanoTime();
        int closed = 0;
        for (SocketWrapperBase<?> one : all) {
            // As long as somebody works on it, it is locked.
            if (!(one instanceof NioSocketWrapper s) || !(one.getLock() instanceof ReentrantLock lock) || lock.isLocked()) continue;
            boolean silent = crowded && System.currentTimeMillis() - s.getLastRead() > PATIENCE_IN_A_CROWD / 1_000_000;
            if (!silent && !(one.getCurrentProcessor() instanceof Processor begun && unfinished(begun, now))) continue;
            one.close();
            closed++;
        }
        if (closed > 100) log.warn("Closed {} connections that said nothing, or did not finish what they wanted to say", closed);
    }

    /** The web server puts a request aside when only its beginning has arrived. */
    private static boolean unfinished(Processor begun, long now) {
        return !begun.isAsync() && begun.getRequest() != null && begun.getRequest().getStartTimeNanos() > 0 && now - begun.getRequest().getStartTimeNanos() > patience();
    }

    private static AbstractEndpoint<?, ?> connections(AbstractProtocol<?> p) {
        try {
            Method m = AbstractProtocol.class.getDeclaredMethod("getEndpoint");
            m.setAccessible(true);
            return (AbstractEndpoint<?, ?>) m.invoke(p);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("The web server was changed", e);
        }
    }
}
