package com.mongoplus.reactive.connection;

import com.mongodb.reactivestreams.client.ClientSession;
import com.mongodb.reactivestreams.client.MongoClient;
import org.junit.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;
import reactor.test.StepVerifier;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * 无需数据库的路由、订阅及事务资源生命周期测试。
 *
 * @author anwen
 */
public class ReactiveMongoClientFactoryTest {

    private final List<String> events = new ArrayList<>();
    private final MongoClient client = testClient();
    private final ReactiveMongoClientFactory factory = new ReactiveMongoClientFactory(client, "main");
    private Mono<Void> commit = Mono.empty();
    private Mono<Void> abort = Mono.empty();
    private RuntimeException startFailure;

    @Test
    public void resolvesRoutesAtSubscriptionAndPropagatesDemand() {
        AtomicInteger callbacks = new AtomicInteger();
        Flux<String> names = factory.execute(connection -> {
            callbacks.incrementAndGet();
            return Flux.just(connection.getDataSource());
        }).subscribeOn(Schedulers.parallel());
        Flux<String> routed = factory.withDataSource("reports", Flux.concat(names,
                factory.withDataSource("master", names.single()), names));
        assertEquals(0, callbacks.get());
        factory.register("reports", client, "reports");
        StepVerifier.create(routed.concatWith(names))
                .expectNext("reports", "master", "reports", "master")
                .verifyComplete();
        assertEquals(4, callbacks.get());

        AtomicInteger requested = new AtomicInteger();
        StepVerifier.create(factory.execute(connection ->
                        Flux.range(1, 10).doOnRequest(n -> requested.addAndGet((int) n))), 0)
                .thenRequest(2).expectNext(1, 2).thenCancel().verify();
        assertEquals(2, requested.get());
    }

    @Test
    public void concurrentSubscriptionsKeepIndependentRoutes() {
        factory.register("reports", client, "reports");
        Mono<String> source = factory.execute(connection -> Mono.just(connection.getDataSource()))
                .single().subscribeOn(Schedulers.parallel());
        Flux<String> routed = Flux.range(0, 128).flatMap(index -> {
            String expected = index % 2 == 0 ? "master" : "reports";
            return factory.withDataSource(expected, source).doOnNext(name -> assertEquals(expected, name));
        }, 16);
        StepVerifier.create(routed).expectNextCount(128).verifyComplete();
    }

    @Test
    public void rejectsUnknownDuplicateAndClosedSourcesWithoutClosingBorrowedClients() {
        Flux<String> names = factory.execute(connection -> Mono.just(connection.getDataSource()));
        assertThrows(IllegalArgumentException.class, () -> factory.register("master", client, "other"));
        assertThrows(IllegalArgumentException.class, () -> factory.register(" ", client, "other"));
        StepVerifier.create(factory.withDataSource("missing", names))
                .verifyError(IllegalArgumentException.class);
        factory.register("other", client, "other");
        factory.close();
        factory.close();
        StepVerifier.create(names).verifyError(IllegalStateException.class);
        assertThrows(IllegalStateException.class, () -> factory.register("more", client, "more"));
        assertTrue(events.isEmpty());
    }

    @Test
    public void completesMonoOnlyAfterCommitAndSessionClose() {
        Sinks.Empty<Void> completion = Sinks.empty();
        commit = completion.asMono();
        Mono<String> work = factory.inTransaction(Mono.just("value"))
                .doOnNext(value -> events.add(value));
        assertTrue(events.isEmpty());
        StepVerifier.create(work)
                .then(() -> assertEvents("start", "commit"))
                .then(() -> assertEquals(Sinks.EmitResult.OK, completion.tryEmitEmpty()))
                .expectNext("value").verifyComplete();
        assertEvents("start", "commit", "close", "value");
    }

    @Test
    public void createsOneSessionPerSubscriptionAndSharesItWithNestedWork() {
        List<ClientSession> sessions = new ArrayList<>();
        Mono<Void> operation = factory.execute(connection -> Mono.just(connection.getSession()))
                .doOnNext(sessions::add).then();
        Mono<Void> work = factory.inTransaction(operation.then(factory.inTransaction(operation)));
        StepVerifier.create(work.then(work)).verifyComplete();
        assertSame(sessions.get(0), sessions.get(1));
        assertSame(sessions.get(2), sessions.get(3));
        assertNotSame(sessions.get(0), sessions.get(2));
        assertEvents("start", "commit", "close", "start", "commit", "close");
    }

    @Test
    public void abortsOnCancelAndOnNestedCancelEvenWhenOuterWorkCompletes() {
        StepVerifier.create(factory.inTransaction(Flux.just(1, 2)).take(1)).expectNext(1).verifyComplete();
        assertEvents("start", "abort", "close");
        Mono<Void> inner = factory.inTransaction(Flux.just(1, 2)).take(1).then();
        StepVerifier.create(factory.inTransaction(inner)).verifyError(IllegalStateException.class);
        assertEvents("start", "abort", "close", "start", "abort", "close");
    }

    @Test
    public void marksRollbackOnlyWhenNestedFailureIsCaught() {
        RuntimeException business = new IllegalArgumentException("business");
        Mono<Void> nested = factory.inTransaction(Mono.<Void>error(business)).onErrorComplete();
        StepVerifier.create(factory.inTransaction(nested))
                .expectErrorSatisfies(error -> assertSame(business, error.getCause())).verify();
        assertEvents("start", "abort", "close");
    }

    @Test
    public void rejectsChangingDataSourceOrFactoryEvenWithTheSameClient() {
        factory.register("other", client, "other");
        Mono<Void> nested = factory.withDataSource("other", Mono.<Void>empty()).onErrorComplete();
        StepVerifier.create(factory.inTransaction(nested)).verifyError(IllegalStateException.class);
        try (ReactiveMongoClientFactory other = new ReactiveMongoClientFactory(client, "main")) {
            StepVerifier.create(factory.inTransaction(other.execute(connection -> Mono.just(1))))
                    .verifyError(IllegalStateException.class);
        }
        assertEvents("start", "abort", "close", "start", "abort", "close");
    }

    @Test
    public void closesSessionOnStartAndCommitErrors() {
        startFailure = new IllegalStateException("start");
        StepVerifier.create(factory.inTransaction(Mono.just(1)))
                .expectErrorSatisfies(error -> assertSame(startFailure, error)).verify();
        assertEvents("start", "close");
        startFailure = null;
        IllegalStateException failure = new IllegalStateException("commit");
        commit = Mono.error(failure);
        StepVerifier.create(factory.inTransaction(Mono.just(1)))
                .expectErrorSatisfies(error -> assertSame(failure, error.getCause())).verify();
        assertEvents("start", "close", "start", "commit", "close");
    }

    @Test
    public void retainsOriginalExceptionAndReportsAbortFailure() {
        RuntimeException business = new IllegalArgumentException("business");
        RuntimeException cleanup = new IllegalStateException("abort");
        abort = Mono.error(cleanup);
        StepVerifier.create(factory.inTransaction(factory.execute(connection -> {
            throw business;
        }))).expectErrorSatisfies(error -> {
            assertSame(business, error);
            assertSame(cleanup, error.getSuppressed()[0]);
        }).verify();
        assertEvents("start", "abort", "close");
    }

    private void assertEvents(String... expected) {
        assertEquals(Arrays.asList(expected), events);
    }

    private MongoClient testClient() {
        return (MongoClient) Proxy.newProxyInstance(MongoClient.class.getClassLoader(),
                new Class<?>[]{MongoClient.class}, (proxy, method, args) -> {
                    if ("startSession".equals(method.getName())) {
                        return Mono.just(testSession());
                    }
                    throw new AssertionError(method);
                });
    }

    // 记录实际订阅提交或回滚的时刻，避免把构造 Publisher 当成已经执行。
    private ClientSession testSession() {
        AtomicBoolean active = new AtomicBoolean();
        return (ClientSession) Proxy.newProxyInstance(ClientSession.class.getClassLoader(),
                new Class<?>[]{ClientSession.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "startTransaction":
                            events.add("start");
                            if (startFailure != null) {
                                throw startFailure;
                            }
                            active.set(true);
                            return null;
                        case "hasActiveTransaction":
                            return active.get();
                        case "commitTransaction":
                            return commit.doOnSubscribe(ignored -> events.add("commit"));
                        case "abortTransaction":
                            return abort.doOnSubscribe(ignored -> events.add("abort"));
                        case "close":
                            events.add("close");
                            return null;
                        default:
                            throw new AssertionError(method);
                    }
                });
    }
}
