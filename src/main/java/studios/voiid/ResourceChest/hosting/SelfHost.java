package studios.voiid.ResourceChest.hosting;

import com.github.retrooper.packetevents.PacketEvents;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ServerChannel;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.util.concurrent.ScheduledFuture;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import studios.voiid.ResourceChest.core.managers.ConfigManager.Hosting;
import studios.voiid.ResourceChest.packs.PackFiles.Local;

public final class SelfHost implements AutoCloseable {
    private static final String ACCEPTOR = "resourcechest-http-accept";
    private static final String GATE = "resourcechest-http";
    private static final String ROUTE = "/resourcechest/";
    private static final int HEADER_LIMIT = 8192;
    private static final int CHUNK_SIZE = 65536;
    private static final int TOTAL_LIMIT = 96;
    private static final byte[] GET = "GET ".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] HEAD = "HEAD ".getBytes(StandardCharsets.US_ASCII);

    private static final class Routes {
        private final Hosting settings;
        private final Map<String, Local> files;
        private int deliveries;

        public Routes(Hosting settings, Map<String, Local> files) {
            this.settings = settings;
            this.files = files;
        }
    }

    private final Set<Channel> listeners = new HashSet<>();
    private final List<Routes> retainedRoutes = new CopyOnWriteArrayList<>();
    private final Set<Channel> downloads = ConcurrentHashMap.newKeySet();
    private final Map<InetAddress, Integer> perAddress = new HashMap<>();
    private final ThreadPoolExecutor disk = new ThreadPoolExecutor(4, 4, 10, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(TOTAL_LIMIT), task -> {
            Thread thread = new Thread(task, "ResourceChest HTTP");
            thread.setDaemon(true);
            return thread;
        });
    private volatile Routes routes;
    private volatile boolean closed;

    public SelfHost() {
        disk.allowCoreThreadTimeOut(true);
    }

    public void configure(Hosting settings, Map<String, Local> files) throws ReflectiveOperationException, IOException {
        if (settings.enabled() && listeners.isEmpty()) {
            Set<Channel> found = listenChannels();
            if (found.isEmpty()) throw new IOException("The Minecraft listener is unavailable for Self Host");
            for (Channel listener : found) {
                listener.pipeline().addFirst(ACCEPTOR, new ChannelInboundHandlerAdapter() {
                    @Override
                    public void channelRead(ChannelHandlerContext context, Object message) {
                        if (message instanceof Channel && (routes != null || !retainedRoutes.isEmpty())) {
                            Channel child = (Channel) message;
                            child.pipeline().addFirst(GATE, new HttpGate());
                        }
                        context.fireChannelRead(message);
                    }
                });
                listeners.add(listener);
            }
        }
        routes = settings.enabled() ? new Routes(settings, files) : null;
    }

    public Runnable retainRoutes() {
        Routes current = routes;
        if (current.deliveries++ == 0) retainedRoutes.add(current);
        return () -> {
            if (--current.deliveries == 0) retainedRoutes.remove(current);
        };
    }

    private Routes routesFor(String hash) {
        Routes current = routes;
        if (current != null && current.files.containsKey(hash)) return current;
        for (Routes retained : retainedRoutes) {
            if (retained.files.containsKey(hash)) return retained;
        }
        return null;
    }

    public void logDownloads(int serverPort, Consumer<String> debug) {
        Routes active = routes;
        if (active == null) return;
        if (active.files.isEmpty()) {
            debug.accept("Self Host is active with no local resource packs");
            return;
        }

        InetSocketAddress listener = listeners.stream()
            .filter(Channel::isActive)
            .map(Channel::localAddress)
            .filter(InetSocketAddress.class::isInstance)
            .map(InetSocketAddress.class::cast)
            .findFirst().orElse(null);
        int port = listener == null ? serverPort : listener.getPort();
        URI specified = active.settings.address();
        URI base;
        if (specified == null) {
            InetAddress bound = listener == null ? null : listener.getAddress();
            String host = bound == null ? "127.0.0.1" : bound.getHostAddress();
            if (bound != null && bound.isAnyLocalAddress()) {
                host = bound instanceof Inet6Address ? "::1" : "127.0.0.1";
            }
            base = address(host, port);
        } else {
            base = specified.getPort() >= 0 || "https".equals(specified.getScheme())
                ? specified : address(specified.getHost(), port);
        }
        if (base == null) return;

        String suffix = specified == null ? " (local URL; AUTO uses the player's login address)" : "";
        active.files.keySet().stream().sorted().forEach(hash ->
            debug.accept("Resource Packs hosted on " + url(base, hash) + suffix));
    }

    private static Set<Channel> listenChannels() throws ReflectiveOperationException {
        Object connection = SpigotReflectionUtil.getMinecraftServerConnectionInstance();
        Set<Channel> result = new HashSet<>();
        if (connection == null) return result;
        for (Class<?> type = connection.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || !List.class.isAssignableFrom(field.getType())) continue;
                field.setAccessible(true);
                Object fieldValue = field.get(connection);
                if (!(fieldValue instanceof List<?>)) continue;
                List<?> values = (List<?>) fieldValue;
                List<?> snapshot;
                synchronized (values) {
                    snapshot = new ArrayList<>(values);
                }
                for (Object value : snapshot) {
                    if (!(value instanceof ChannelFuture)) continue;
                    ChannelFuture future = (ChannelFuture) value;
                    if (future.channel() instanceof ServerChannel
                        && future.channel().localAddress() instanceof InetSocketAddress && future.channel().isActive()) {
                        result.add(future.channel());
                    }
                }
            }
        }
        return result;
    }

    public URI baseFor(Player player, String loginAddress, int serverPort) {
        Routes active = routes;
        if (active == null) return null;
        URI specified = active.settings.address();
        if (specified != null && (specified.getPort() >= 0 || specified.getScheme().equals("https"))) {
            return specified;
        }
        Object connection = PacketEvents.getAPI().getPlayerManager().getChannel(player);
        if (connection instanceof Channel && ((Channel) connection).localAddress() instanceof InetSocketAddress) {
            InetSocketAddress address = (InetSocketAddress) ((Channel) connection).localAddress();
            serverPort = address.getPort();
            if (specified == null && (loginAddress == null || loginAddress.trim().isEmpty())) {
                loginAddress = address.getAddress().getHostAddress();
            }
        }
        if (specified != null) return address(specified.getHost(), serverPort);
        if (loginAddress == null || loginAddress.trim().isEmpty()) return null;
        try {
            String target = loginAddress.trim();
            int separator = target.indexOf('\0');
            if (separator >= 0) target = target.substring(0, separator);
            URI uri = URI.create("http://" + target);
            if (uri.getHost() != null && uri.getUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getRawPath().isEmpty() && uri.getPort() <= 65535) {
                return address(uri.getHost(), uri.getPort() > 0 ? uri.getPort() : serverPort);
            }
        } catch (IllegalArgumentException ignored) {
            // An invalid handshake address can only affect this player's offer.
        }
        return null;
    }

    private static URI address(String host, int port) {
        try {
            return new URI("http", null, host, port, null, null, null);
        } catch (URISyntaxException invalid) {
            return null;
        }
    }

    public static String url(URI base, String hash) {
        return base.resolve(ROUTE + hash + ".zip").toASCIIString();
    }

    private synchronized boolean acquire(Channel channel, InetAddress remote, int limit) {
        int count = perAddress.getOrDefault(remote, 0);
        if (closed || downloads.size() >= TOTAL_LIMIT || (limit >= 0 && count >= limit)) return false;
        downloads.add(channel);
        perAddress.put(remote, count + 1);
        channel.closeFuture().addListener(future -> release(channel, remote));
        return true;
    }

    private synchronized void release(Channel channel, InetAddress remote) {
        if (downloads.remove(channel)) perAddress.computeIfPresent(remote, (key, count) -> count <= 1 ? null : count - 1);
    }

    @Override
    public void close() {
        closed = true;
        routes = null;
        retainedRoutes.clear();
        for (Channel listener : listeners) {
            if (listener.pipeline().get(ACCEPTOR) != null) listener.pipeline().remove(ACCEPTOR);
        }
        listeners.clear();
        for (Channel download : downloads) download.close();
        disk.shutdownNow();
    }

    private final class HttpGate extends ByteToMessageDecoder {
        private boolean http;
        private boolean handled;
        private int scanOffset;
        private java.util.concurrent.ScheduledFuture<?> deadline;

        @Override
        protected void decode(ChannelHandlerContext context, ByteBuf input, List<Object> out) {
            if (handled) {
                input.skipBytes(input.readableBytes());
                return;
            }
            if (!http) {
                boolean get = prefix(input, GET);
                boolean head = prefix(input, HEAD);
                if (!get && !head) {
                    out.add(input.readSlice(input.readableBytes()).retain());
                    context.pipeline().remove(this);
                    return;
                }
                if (input.readableBytes() < (get ? GET.length : HEAD.length)) return;
                http = true;
                deadline = context.executor().schedule(() -> context.close(), 10, TimeUnit.SECONDS);
                context.channel().closeFuture().addListener(future -> deadline.cancel(false));
            }
            int start = input.readerIndex();
            int end = Math.min(input.writerIndex(), start + HEADER_LIMIT);
            for (int i = start + scanOffset; i + 3 < end; i++) {
                if (input.getByte(i) == '\r' && input.getByte(i + 1) == '\n'
                    && input.getByte(i + 2) == '\r' && input.getByte(i + 3) == '\n') {
                    String request = input.toString(start, i - start, StandardCharsets.US_ASCII);
                    input.skipBytes(input.readableBytes());
                    handled = true;
                    deadline.cancel(false);
                    serve(context, request);
                    return;
                }
            }
            scanOffset = Math.max(0, end - start - 3);
            if (input.readableBytes() >= HEADER_LIMIT) {
                handled = true;
                input.skipBytes(input.readableBytes());
                respond(context, "431 Request Header Fields Too Large");
            }
        }
    }

    private static boolean prefix(ByteBuf input, byte[] prefix) {
        for (int i = 0; i < Math.min(input.readableBytes(), prefix.length); i++) {
            if (input.getByte(input.readerIndex() + i) != prefix[i]) return false;
        }
        return true;
    }

    private void serve(ChannelHandlerContext context, String request) {
        String[] lines = request.split("\r\n");
        String[] start = lines[0].split(" ", -1);
        if (start.length != 3 || !(start[2].equals("HTTP/1.1") || start[2].equals("HTTP/1.0"))) {
            respond(context, "400 Bad Request");
            return;
        }
        String target = start[1].split("\\?", 2)[0];
        if (!target.matches(ROUTE + "[0-9a-f]{40}\\.zip")) {
            respond(context, "404 Not Found");
            return;
        }
        String hash = target.substring(ROUTE.length(), target.length() - 4);
        Routes active = routesFor(hash);
        if (active == null) {
            respond(context, "404 Not Found");
            return;
        }
        Local file = active.files.get(hash);
        Map<String, String> headers = new HashMap<String, String>();
        for (int index = 1; index < lines.length; index++) {
            int colon = lines[index].indexOf(':');
            if (colon > 0) {
                headers.put(lines[index].substring(0, colon).toLowerCase(Locale.ROOT), lines[index].substring(colon + 1).trim());
            }
        }
        if (active.settings.gameOnly() && !headers.getOrDefault("user-agent", "").startsWith("Minecraft Java/") && !(headers.containsKey("x-minecraft-version") && (headers.containsKey("x-minecraft-uuid") || headers.containsKey("x-minecraft-username")))) {
            respond(context, "403 Forbidden");
            return;
        }
        InetAddress remote = ((InetSocketAddress) context.channel().remoteAddress()).getAddress();
        if (!acquire(context.channel(), remote, active.settings.simultaneous())) {
            respond(context, "429 Too Many Requests");
            return;
        }
        Download download = new Download(context, file, active.settings.megabytes(), start[0].equals("HEAD"));
        context.channel().closeFuture().addListener(future -> download.close());
        ScheduledFuture<?> timeout = context.executor().schedule(() -> {
            context.close();
        }, 10, TimeUnit.MINUTES);
        context.channel().closeFuture().addListener(future -> timeout.cancel(false));
        submit(context, download::start);
    }

    private void submit(ChannelHandlerContext context, Runnable operation) {
        try {
            disk.execute(operation);
        } catch (RejectedExecutionException unavailable) {
            context.close();
        }
    }

    private static void respond(ChannelHandlerContext context, String status) {
        context.writeAndFlush(headers(status, 0, false)).addListener(ChannelFutureListener.CLOSE);
    }

    private static ByteBuf headers(String status, long length, boolean zip) {
        String header = "HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Length: " + length + "\r\n"
            + (zip ? "Content-Type: application/zip\r\nCache-Control: private, max-age=86400\r\n" : "")
            + "\r\n";
        return Unpooled.copiedBuffer(header, StandardCharsets.US_ASCII);
    }

    private final class Download {
        private final ChannelHandlerContext context;
        private final Local file;
        private final long bytesPerSecond;
        private final boolean head;
        private volatile InputStream input;
        private long remaining;
        private long nextWrite;

        Download(ChannelHandlerContext context, Local file, int megabytes, boolean head) {
            this.context = context;
            this.file = file;
            this.bytesPerSecond = megabytes * 1024L * 1024L;
            this.head = head;
        }

        void start() {
            if (!context.channel().isActive()) return;
            try {
                if (!file.isCurrent()) {
                    respond(context, "410 Gone");
                    return;
                }
                if (!head) {
                    input = Channels.newInputStream(Files.newByteChannel(file.path(),
                        StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
                    if (!context.channel().isActive()) {
                        close();
                        return;
                    }
                    if (!file.isCurrent()) {
                        respond(context, "410 Gone");
                        return;
                    }
                }
                remaining = file.attributes().size();
                ChannelFuture header = context.writeAndFlush(headers("200 OK", remaining, true));
                if (head) header.addListener(ChannelFutureListener.CLOSE);
                else header.addListener(future -> {
                    if (future.isSuccess()) submit(context, this::next);
                    else context.close();
                });
            } catch (IOException failure) {
                respond(context, "404 Not Found");
            }
        }

        void next() {
            if (!context.channel().isActive()) return;
            try {
                byte[] bytes = new byte[(int) Math.min(CHUNK_SIZE, remaining)];
                new DataInputStream(input).readFully(bytes);
                if (bytes.length == 0) {
                    context.close();
                    return;
                }
                remaining -= bytes.length;
                context.writeAndFlush(Unpooled.wrappedBuffer(bytes)).addListener(future -> {
                    if (!future.isSuccess() || remaining == 0) {
                        context.close();
                        return;
                    }
                    long now = System.nanoTime();
                    long delay = 0;
                    if (bytesPerSecond > 0) {
                        nextWrite = Math.max(now, nextWrite) + bytes.length * 1000000000L / bytesPerSecond;
                        delay = nextWrite - now;
                    }
                    context.executor().schedule(() -> {
                        if (context.channel().isActive()) submit(context, this::next);
                    }, delay, TimeUnit.NANOSECONDS);
                });
            } catch (IOException failure) {
                context.close();
            }
        }

        void close() {
            InputStream stream = input;
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                    // The response already ended.
                }
            }
        }
    }
}