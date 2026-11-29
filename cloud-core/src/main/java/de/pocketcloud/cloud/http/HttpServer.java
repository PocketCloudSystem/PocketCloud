package de.pocketcloud.cloud.http;

import de.pocketcloud.api.network.traffic.TrafficDirection;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.config.sub.SslConfiguration;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.http.handler.RouterInboundHandler;
import de.pocketcloud.cloud.http.traffic.HttpTrafficMonitor;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufHolder;
import io.netty.channel.*;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.ssl.NotSslRecordException;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.stream.ChunkedWriteHandler;
import io.netty.pkitesting.CertificateBuilder;
import io.netty.pkitesting.X509Bundle;
import io.netty.util.ReferenceCountUtil;
import io.netty.util.concurrent.DefaultThreadFactory;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

import javax.net.ssl.SSLException;
import java.net.SocketAddress;
import java.util.concurrent.TimeUnit;

@Getter
@Accessors(fluent = true)
public final class HttpServer {

    private final Router router;

    @Getter(AccessLevel.NONE)
    private EventLoopGroup bossGroup;

    @Getter(AccessLevel.NONE)
    private EventLoopGroup workerGroup;

    private boolean started = false;
    private final SocketAddress address;
    private final String authToken;

    @Getter(AccessLevel.NONE)
    private SslContext sslContext = null;

    public HttpServer(SocketAddress address, String authToken) {
        this.address = address;
        this.authToken = authToken;
        this.router = new Router(PocketCloud.instance().config().httpServer().routePrefix());
    }

    private synchronized void initializeEventLoops() {
        if (bossGroup == null || bossGroup.isShuttingDown() || bossGroup.isShutdown()) {
            bossGroup = new MultiThreadIoEventLoopGroup(
                    new DefaultThreadFactory("HttpBossGroup"),
                    NioIoHandler.newFactory()
            );
        }

        if (workerGroup == null || workerGroup.isShuttingDown() || workerGroup.isShutdown()) {
            workerGroup = new MultiThreadIoEventLoopGroup(
                    new DefaultThreadFactory("HttpWorkerGroup"),
                    NioIoHandler.newFactory()
            );
        }
    }

    public void start() {
        if (started) return;
        try {
            initializeEventLoops();

            try {
                sslContext = buildSslContext(PocketCloud.instance().config().httpServer().ssl());
            } catch (Exception e) {
                CloudLogger.get().exception("Unexpected exception caught while creating the SslContent, not starting server...", e);
                return;
            }

            if (sslContext != null) {
                CloudLogger.get().info("§bHTTP server §rwill use §aTLS§r. §8(§e{}§8).", PocketCloud.instance().config().httpServer().ssl().selfSigned() ? "self-signed" : "certificate file");
            } else {
                CloudLogger.get().info("§bHTTP server §rrunning without TLS§r.");
            }

            new ServerBootstrap()
                    .channelFactory(NioServerSocketChannel::new)
                    .group(bossGroup, workerGroup)
                    .childHandler(new ChannelInitializer<SocketChannel>() {

                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ChannelPipeline p = ch.pipeline();

                            p.addFirst("traffic-counter", new ChannelDuplexHandler() {

                                @Override
                                public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                                    if (msg instanceof ByteBuf byteBuf) {
                                        PocketCloud.instance().traffic().pushBytes(HttpTrafficMonitor.class, TrafficDirection.IN, byteBuf.readableBytes());
                                    }

                                    super.channelRead(ctx, msg);
                                }

                                @Override
                                public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
                                    int bytes = 0;
                                    if (msg instanceof ByteBuf byteBuf) {
                                        bytes = byteBuf.readableBytes();
                                    } else if (msg instanceof ByteBufHolder holder) {
                                        if (holder.content() != null) {
                                            bytes = holder.content().readableBytes();
                                        }
                                    }

                                    if (bytes > 0) {
                                        PocketCloud.instance().traffic().pushBytes(HttpTrafficMonitor.class, TrafficDirection.OUT, bytes);
                                    }

                                    super.write(ctx, msg, promise);
                                }
                            });

                            if (sslContext != null) {
                                p.addLast(sslContext.newHandler(ch.alloc()));
                            }

                            p.addLast(new ChannelInboundHandlerAdapter() {

                                @Override
                                public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
                                    if (cause instanceof DecoderException de && de.getCause() instanceof NotSslRecordException) {
                                        ctx.close();
                                        return;
                                    }

                                    // a client that rejects the certificate (e.g. https://<ip> with a certificate for the domain): its problem, not ours
                                    if (cause instanceof DecoderException de && de.getCause() instanceof SSLException ssl) {
                                        CloudLogger.get().debug("TLS handshake with " + ctx.channel().remoteAddress() + " failed: " + ssl.getMessage());
                                        ctx.close();
                                        return;
                                    }

                                    ctx.fireExceptionCaught(cause);
                                }
                            });

                            p.addLast(new HttpServerCodec());
                            p.addLast(new HttpObjectAggregator(10 * 1024 * 1024));
                            p.addLast(new ChunkedWriteHandler());

                            p.addLast(new RouterInboundHandler(router));
                        }
                    })
                    .bind(address)
                    .addListener(_ -> Thread.currentThread().setName("HttpServer"))
                    .sync();

            started = true;
            CloudLogger.get().info("§bHTTP server §rhas been §aestablished §ron §b{}§r.", address.toString());
        } catch (Exception e) {
            CloudLogger.get().exception("Failed to establish HTTP server", e);
        }
    }

    public SslContext buildSslContext(SslConfiguration config) throws Exception {
        if (!config.enabled()) {
            return null;
        }

        if (config.selfSigned()) {
            X509Bundle bundle = new CertificateBuilder()
                    .subject("CN=" + config.selfSignedHostname())
                    .addSanDnsName(config.selfSignedHostname())
                    .setIsCertificateAuthority(true)
                    .buildSelfSigned();

            return SslContextBuilder
                    .forServer(bundle.toKeyManagerFactory())
                    .build();
        }

        return SslContextBuilder.forServer(
                config.certFile(),
                config.privateKeyFile(),
                config.hasKeyPassword() ? config.keyPassword() : null
        ).build();
    }

    public Router router() {
        return router;
    }

    public void close() {
        // the event loop groups only exist once the server has been started (HTTP may be disabled)
        if (bossGroup != null) bossGroup.shutdownGracefully(0, 1, TimeUnit.SECONDS);
        if (workerGroup != null) workerGroup.shutdownGracefully(0, 1, TimeUnit.SECONDS);
        if (sslContext != null) ReferenceCountUtil.release(sslContext);
        sslContext = null;
        started = false; // else a reload that turns HTTP on again is ignored
    }
}