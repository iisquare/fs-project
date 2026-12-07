package com.iisquare.fs.web.agent.core;

import org.apache.http.client.methods.HttpGet;
import org.junit.Assert;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

public class AgenticCancellationTest {

    @Test
    public void stopAbortsBoundRequests() {
        AgenticCancellation cancellation = new AgenticCancellation();
        HttpGet first = new HttpGet("http://127.0.0.1/first");
        HttpGet second = new HttpGet("http://127.0.0.1/second");
        cancellation.bind(first);
        cancellation.bind(second);

        cancellation.stop();

        Assert.assertTrue(cancellation.isStopped());
        Assert.assertTrue(first.isAborted());
        Assert.assertTrue(second.isAborted());
    }

    @Test(expected = AgenticCancelledException.class)
    public void checkRejectsStoppedRun() {
        AgenticCancellation cancellation = new AgenticCancellation();
        cancellation.stop();
        cancellation.check();
    }

    @Test
    public void stopRunsRegisteredCancellationActions() {
        AgenticCancellation cancellation = new AgenticCancellation();
        AtomicInteger stopped = new AtomicInteger();
        cancellation.register(stopped::incrementAndGet);

        cancellation.stop();

        Assert.assertEquals(1, stopped.get());
    }

    @Test
    public void registrationAfterStopRunsImmediately() {
        AgenticCancellation cancellation = new AgenticCancellation();
        cancellation.stop();
        AtomicInteger stopped = new AtomicInteger();

        cancellation.register(stopped::incrementAndGet);

        Assert.assertEquals(1, stopped.get());
    }
}
