/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.tomcat.util.net;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.Assert;
import org.junit.Test;

public class TestAprEndpointCloseRace {

    private AprEndpoint.AprSocketWrapper newClosedWrapper() {
        AprEndpoint endpoint = new AprEndpoint();
        // Fresh endpoint => isSSLEnabled() is false => heap SocketBufferHandler,
        // no direct buffer, so constructing the wrapper touches no native code.
        AprEndpoint.AprSocketWrapper wrapper =
                new AprEndpoint.AprSocketWrapper(Long.valueOf(1), endpoint);
        // Same-package access to the protected AtomicBoolean. Marking the
        // wrapper closed makes every populate*() bail at isClosed() and makes
        // close()'s state CAS a no-op, so JNI is never reached.
        wrapper.closed.set(true);
        return wrapper;
    }

    /**
     * Prove close() takes the socket wrapper monitor that
     * SocketProcessorBase.run() and the HTTP/2 writes hold: while the main
     * thread holds the monitor, a worker calling close() must block. Once the
     * main thread releases it, the worker proceeds.
     */
    @Test
    public void testCloseBlocksOnSocketWrapperMonitor() throws Exception {
        assertContends(null);
    }

    @Test
    public void testPopulateRemoteAddrBlocksOnSocketWrapperMonitor() throws Exception {
        assertContends(Op.REMOTE_ADDR);
    }

    @Test
    public void testPopulateRemoteHostBlocksOnSocketWrapperMonitor() throws Exception {
        assertContends(Op.REMOTE_HOST);
    }

    @Test
    public void testPopulateRemotePortBlocksOnSocketWrapperMonitor() throws Exception {
        assertContends(Op.REMOTE_PORT);
    }

    @Test
    public void testPopulateLocalNameBlocksOnSocketWrapperMonitor() throws Exception {
        assertContends(Op.LOCAL_NAME);
    }

    @Test
    public void testPopulateLocalAddrBlocksOnSocketWrapperMonitor() throws Exception {
        assertContends(Op.LOCAL_ADDR);
    }

    @Test
    public void testPopulateLocalPortBlocksOnSocketWrapperMonitor() throws Exception {
        assertContends(Op.LOCAL_PORT);
    }

    private enum Op {
        REMOTE_ADDR, REMOTE_HOST, REMOTE_PORT, LOCAL_NAME, LOCAL_ADDR, LOCAL_PORT
    }

    /*
     * A null op means close().
     */
    private void assertContends(final Op op) throws Exception {
        final AprEndpoint.AprSocketWrapper wrapper = newClosedWrapper();

        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);

        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                started.countDown();
                invoke(wrapper, op);
                finished.countDown();
            }
        });
        worker.setDaemon(true);

        synchronized (wrapper) {
            worker.start();

            Assert.assertTrue("Worker did not start", started.await(5, TimeUnit.SECONDS));

            // The worker must block on the socket wrapper monitor we hold.
            Assert.assertFalse(op + " completed while the socket wrapper monitor was held",
                    finished.await(500, TimeUnit.MILLISECONDS));
            Assert.assertEquals(op + " did not block on the socket wrapper monitor",
                    Thread.State.BLOCKED, worker.getState());
        }

        // After releasing, the worker must be able to proceed.
        Assert.assertTrue(op + " did not complete after the monitor was released",
                finished.await(5, TimeUnit.SECONDS));
    }

    private static void invoke(AprEndpoint.AprSocketWrapper wrapper, Op op) {
        if (op == null) {
            wrapper.close();
            return;
        }
        switch (op) {
        case REMOTE_ADDR:
            wrapper.populateRemoteAddr();
            break;
        case REMOTE_HOST:
            wrapper.populateRemoteHost();
            break;
        case REMOTE_PORT:
            wrapper.populateRemotePort();
            break;
        case LOCAL_NAME:
            wrapper.populateLocalName();
            break;
        case LOCAL_ADDR:
            wrapper.populateLocalAddr();
            break;
        case LOCAL_PORT:
            wrapper.populateLocalPort();
            break;
        default:
            throw new IllegalArgumentException(String.valueOf(op));
        }
    }
}
