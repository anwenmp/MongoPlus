package com.mongoplus.regression;

import com.mongodb.connection.ConnectionId;
import com.mongodb.event.CommandEvent;
import com.mongoplus.model.command.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;
import static org.junit.jupiter.api.Assertions.*;

/** Couple replies to the original command even when different connections complete out of order. */
abstract class ConcurrentLive extends Live {
    private record Request(ConnectionId connection, int requestId) {
        Request(CommandEvent event) {
            this(event.getConnectionDescription().getConnectionId(), event.getRequestId());
        }
    }
    private final Map<Request,Integer> pending=new HashMap<>();

    @Override public synchronized void commandStarted(CommandStarted event) {
        super.commandStarted(event);
        int index=commands.size()-1;
        results.add(null);
        assertNull(pending.put(new Request(event.getCommandStartedEvent()),index));
    }

    private void pair(CommandEvent event) {
        Integer slot=pending.remove(new Request(event));
        assertNotNull(slot,"Response without a captured request");
        assertTrue(commands.get(slot).containsKey(event.getCommandName()));
        assertNull(results.set(slot,results.remove(results.size()-1)));
    }

    @Override public synchronized void commandSucceeded(CommandSucceeded event) {
        super.commandSucceeded(event);
        pair(event.getCommandSucceededEvent());
    }

    @Override public synchronized void commandFailed(CommandFailed event) {
        super.commandFailed(event);
        pair(event.getCommandFailedEvent());
    }

    @Override synchronized void reset() {
        assertTrue(pending.isEmpty(),"Unfinished commands");
        super.reset();
    }

    <T> List<T> race(int participants, IntFunction<T> action) throws Exception {
        var start=new CyclicBarrier(participants);
        var pool=Executors.newFixedThreadPool(participants);
        try {
            var work=new ArrayList<Future<T>>();
            for (int i=0;i<participants;i++) {
                int worker=i;
                work.add(pool.submit(()->{
                    start.await(30,TimeUnit.SECONDS);
                    return action.apply(worker);
                }));
            }
            var values=new ArrayList<T>();
            for(var task:work) values.add(task.get(120,TimeUnit.SECONDS));
            assertTrue(pending.isEmpty(),"Unfinished concurrent commands");
            return values;
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(60,TimeUnit.SECONDS),"Workers must finish before cleanup");
        }
    }
}
