package net.methanium.veiled.hosting.catalogue.json;

import java.io.*;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

public final class BoundedHttpBody implements HttpResponse.BodySubscriber<byte[]> {
    private final int maximum;
    private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    private final CompletableFuture<byte[]> result=new CompletableFuture<>();
    private Flow.Subscription subscription;
    public BoundedHttpBody(int maximum) { if (maximum<1) throw new IllegalArgumentException("Invalid response limit"); this.maximum=maximum; }
    @Override public CompletionStage<byte[]> getBody() { return result; }
    @Override public void onSubscribe(Flow.Subscription subscription) { this.subscription=subscription; subscription.request(1); }
    @Override public void onNext(List<ByteBuffer> chunks) {
        for (ByteBuffer chunk : chunks) {
            int count=chunk.remaining();
            if (count>maximum-bytes.size()) { subscription.cancel(); result.completeExceptionally(new IOException("HTTP response limit")); return; }
            byte[] owned=new byte[count]; chunk.get(owned); bytes.writeBytes(owned);
        }
        subscription.request(1);
    }
    @Override public void onError(Throwable error) { result.completeExceptionally(error); }
    @Override public void onComplete() { result.complete(bytes.toByteArray()); }
}
