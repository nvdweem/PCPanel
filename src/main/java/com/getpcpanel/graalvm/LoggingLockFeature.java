package com.getpcpanel.graalvm;

import java.util.concurrent.locks.ReentrantLock;

import org.graalvm.nativeimage.hosted.Feature;

/**
 * Puts a free lock in the native image in place of the one of the logging's context factory. Classes that make their logger
 * while the image is built take that lock on several threads, and the builder refuses an image that holds a thread, which a
 * lock does while it is taken. Named in {@code native-image.properties}.
 */
public final class LoggingLockFeature implements Feature {
    static final String FACTORY = "org.jboss.logmanager.log4j.JBossLoggerContextFactory";
    static final String LOCK = "lock";

    @Override
    public String getDescription() {
        return "Keeps threads of the build out of the logging's lock";
    }

    @Override
    public void beforeAnalysis(BeforeAnalysisAccess access) {
        var free = new ReentrantLock();
        try {
            access.registerFieldValueTransformer(access.findClassByName(FACTORY).getDeclaredField(LOCK), (receiver, original) -> free);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(FACTORY + " has no lock of that name", e);
        }
    }
}
