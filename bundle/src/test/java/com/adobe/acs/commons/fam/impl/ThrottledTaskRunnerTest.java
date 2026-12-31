/*
 * ACS AEM Commons
 *
 * Copyright (C) 2013 - 2023 Adobe
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.adobe.acs.commons.fam.impl;

import com.adobe.acs.commons.fam.ThrottledTaskRunner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.management.NotCompliantMBeanException;

import org.apache.commons.lang3.SystemUtils;
import org.apache.sling.testing.mock.osgi.junit.OsgiContext;
import org.junit.Rule;
import org.junit.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

public class ThrottledTaskRunnerTest {

    @Rule
    public final OsgiContext osgiContext = new OsgiContext();

    private static final Logger log = LoggerFactory.getLogger(ThrottledTaskRunnerTest.class);

    @Test
    public void testExecutionOrderOverflow() throws NotCompliantMBeanException, InterruptedException {
        assumeFalse("Test unstable on Mac OS, skipping execution on that OS!", SystemUtils.IS_OS_MAC);
        ThrottledTaskRunner ttr = osgiContext.registerService(new ThrottledTaskRunnerImpl());

        List<Long> executions = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch finished = new CountDownLatch(20);

        ttr.setThreadPoolSize(1);
        ttr.pauseExecution();

        for (int i = 0; i < 10; i++) {
            int finalI = i;
            ttr.scheduleWork(() -> {
                log.info("very low priority: {}", finalI);
                executions.add(1L);
                finished.countDown();
            }, Integer.MIN_VALUE);
        }

        for (int i = 0; i < 10; i++) {
            int finalI = i;
            ttr.scheduleWork(() -> {
                log.info("very high priority: {}", finalI);
                executions.add(5L);
                finished.countDown();
            }, Integer.MAX_VALUE);
        }

        ttr.resumeExecution();

        assertTrue("tasks did not finish in time", finished.await(10, TimeUnit.SECONDS));

        // all high priority items must be executed before the first low priority item
        assertEquals("wrong number of items executed", 20, executions.size());
        for (int i = 0; i < 20; i++) {
            assertEquals("wrong priority for item: " + i, i < 10 ? 5L : 1L, executions.get(i).longValue());
        }

    }

    @Test
    public void testExecutionOrder() throws NotCompliantMBeanException, InterruptedException {
        assumeFalse("Test unstable on Mac OS, skipping execution on that OS!", SystemUtils.IS_OS_MAC);
        ThrottledTaskRunner ttr = osgiContext.registerService(new ThrottledTaskRunnerImpl());

        final List<Long> executions = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch finished = new CountDownLatch(20);

        ttr.setThreadPoolSize(1);
        ttr.pauseExecution();

        for (int i = 0; i < 10; i++) {
            int finalI = i;
            ttr.scheduleWork(() -> {
                log.info("normal priority: {}", finalI);
                executions.add(1L);
                finished.countDown();
            }, 1);
        }

        for (int i = 0; i < 10; i++) {
            int finalI = i;
            ttr.scheduleWork(() -> {
                log.info("high priority: {}", finalI);
                executions.add(5L);
                finished.countDown();
            }, 5);
        }

        ttr.resumeExecution();

        assertTrue("tasks did not finish in time", finished.await(10, TimeUnit.SECONDS));

        // all high priority items must be executed before the first low priority item
        assertEquals("wrong number of items executed", 20, executions.size());
        for (int i = 0; i < 20; i++) {
            assertEquals("wrong priority for item: " + i, i < 10 ? 5L : 1L, executions.get(i).longValue());
        }

    }


    @Test
    public void assertFifoOrder() throws NotCompliantMBeanException, InterruptedException {
        ThrottledTaskRunner ttr = osgiContext.registerService(new ThrottledTaskRunnerImpl());

        List<Integer> executions = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch finished = new CountDownLatch(100);

        ttr.setThreadPoolSize(1);
        ttr.pauseExecution();

        for (int i = 0; i < 100; i++) {
            int finalI = i;
            ttr.scheduleWork(() -> {
                log.info("Executed job: {}", finalI);
                executions.add(finalI);
                finished.countDown();
            }, Integer.MIN_VALUE);
        }


        ttr.resumeExecution();

        assertTrue("tasks did not finish in time", finished.await(10, TimeUnit.SECONDS));

        assertEquals("wrong number of items executed", 100, executions.size());
        for (int i = 0; i < 100; i++) {
            assertEquals("wrong value for item: " + i, i, executions.get(i).longValue());
        }

    }

    @Test
    public void testResumeWithWaitingAndNewTasks() throws NotCompliantMBeanException, InterruptedException {
        ThrottledTaskRunner ttr = osgiContext.registerService(new ThrottledTaskRunnerImpl());

        List<String> executions = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(4);

        ttr.setThreadPoolSize(1);

        // block the only thread, so that the next tasks have to wait in the queue
        ttr.scheduleWork(() -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue("blocking task did not start in time", started.await(10, TimeUnit.SECONDS));
        for (int i = 1; i <= 2; i++) {
            String name = "waiting " + i;
            ttr.scheduleWork(() -> {
                executions.add(name);
                finished.countDown();
            }, 1);
        }

        ttr.pauseExecution();
        for (int i = 1; i <= 2; i++) {
            String name = "new " + i;
            ttr.scheduleWork(() -> {
                executions.add(name);
                finished.countDown();
            }, 5);
        }
        ttr.resumeExecution();

        assertTrue("tasks did not finish in time", finished.await(10, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("new 1", "new 2", "waiting 1", "waiting 2"), executions);
    }
}
