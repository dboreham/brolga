/*
 *  Copyright 2014 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TLogger to java.util.logging.Logger,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.logging;

import brolga.internal.ShutdownHooks;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * A named logger in the hierarchy the dots in its name describe. The root logger, named
 * {@code ""}, has level {@code INFO} and a {@link ConsoleHandler}; any other logger inherits its
 * level from the nearest ancestor that sets one and passes records on to its parents' handlers.
 * No configuration file is read and loggers are never collected. The root logger is created on
 * first use, because this runtime runs class initializers before {@code main} and {@code System}'s
 * last, so the deprecated field {@code global} is absent.
 *
 * <p>The root logger gets its console handler when its handlers are first listed, changed or
 * published to, as JVM probes show. The handler takes {@code System.err} and the format property
 * as they are then, so a program can set both after creating its loggers.
 */
public class Logger {
    public static final String GLOBAL_LOGGER_NAME = "global";

    private static final Map<String, Logger> loggers = new HashMap<>();
    // Guards the registry. No program can take it, so none holds up the shutdown with it: the JVM
    // ends with Logger.class held, and closes its handlers (fixture LoggingShutdownLocks).
    private static final Object registry = new Object();
    private static Logger root;
    private static boolean consoleAdded;
    private static boolean closingAtEnd;

    private final String name;
    private Logger parent;
    private Level level;
    private final List<Handler> handlers = new ArrayList<>();
    private boolean useParentHandlers = true;
    private Filter filter;

    /** A logger that belongs to no hierarchy until it is given a parent. */
    protected Logger(String name, String resourceBundleName) {
        if (resourceBundleName != null) {
            throw new UnsupportedOperationException("resource bundles are not supported");
        }
        this.name = name;
    }

    public static final Logger getGlobal() {
        return getLogger(GLOBAL_LOGGER_NAME);
    }

    /**
     * The logger with this name, created when it does not exist. Its parent is the nearest
     * existing ancestor, and existing descendants that had a more distant parent adopt it.
     */
    public static Logger getLogger(String name) {
        Objects.requireNonNull(name);
        synchronized (registry) {
            return registered(name);
        }
    }

    private static Logger registered(String name) {
        Logger logger = loggers.get(name);
        if (logger != null) {
            return logger;
        }
        Logger rootLogger = root();
        if (name.isEmpty()) {
            return rootLogger;
        }
        logger = new Logger(name, null);
        logger.parent = nearestAncestor(name);
        for (Logger other : loggers.values()) {
            if (other.name.startsWith(name + ".") && other.parent.name.length() < name.length()) {
                other.parent = logger;
            }
        }
        loggers.put(name, logger);
        return logger;
    }

    /** A new logger with no name, whose parent is the root logger. */
    public static Logger getAnonymousLogger() {
        synchronized (registry) {
            Logger logger = new Logger(null, null);
            logger.parent = root();
            return logger;
        }
    }

    private static Logger root() {
        if (root == null) {
            root = new Logger("", null);
            root.level = Level.INFO;
            loggers.put("", root);
        }
        return root;
    }

    private static Logger nearestAncestor(String name) {
        for (int dot = name.lastIndexOf('.'); dot > 0; dot = name.lastIndexOf('.', dot - 1)) {
            Logger ancestor = loggers.get(name.substring(0, dot));
            if (ancestor != null) {
                return ancestor;
            }
        }
        return root;
    }

    public void log(LogRecord record) {
        if (!isLoggable(record.getLevel()) || filter != null && !filter.isLoggable(record)) {
            return;
        }
        // An ancestor's handlers get the record whatever that ancestor's level and filter are.
        for (Logger logger = this; logger != null;
                logger = logger.getUseParentHandlers() ? logger.getParent() : null) {
            for (Handler handler : logger.getHandlers()) {
                handler.publish(record);
            }
        }
    }

    private void doLog(LogRecord record) {
        record.setLoggerName(name);
        log(record);
    }

    public void log(Level level, String msg) {
        if (isLoggable(level)) {
            doLog(new LogRecord(level, msg));
        }
    }

    public void log(Level level, Supplier<String> msgSupplier) {
        if (isLoggable(level)) {
            doLog(new LogRecord(level, msgSupplier.get()));
        }
    }

    public void log(Level level, String msg, Object param1) {
        if (isLoggable(level)) {
            LogRecord record = new LogRecord(level, msg);
            record.setParameters(new Object[] { param1 });
            doLog(record);
        }
    }

    public void log(Level level, String msg, Object[] params) {
        if (isLoggable(level)) {
            LogRecord record = new LogRecord(level, msg);
            record.setParameters(params);
            doLog(record);
        }
    }

    public void log(Level level, String msg, Throwable thrown) {
        if (isLoggable(level)) {
            LogRecord record = new LogRecord(level, msg);
            record.setThrown(thrown);
            doLog(record);
        }
    }

    public void log(Level level, Throwable thrown, Supplier<String> msgSupplier) {
        if (isLoggable(level)) {
            LogRecord record = new LogRecord(level, msgSupplier.get());
            record.setThrown(thrown);
            doLog(record);
        }
    }

    public void logp(Level level, String sourceClass, String sourceMethod, String msg) {
        if (isLoggable(level)) {
            doLog(sourced(new LogRecord(level, msg), sourceClass, sourceMethod));
        }
    }

    public void logp(Level level, String sourceClass, String sourceMethod,
            Supplier<String> msgSupplier) {
        if (isLoggable(level)) {
            doLog(sourced(new LogRecord(level, msgSupplier.get()), sourceClass, sourceMethod));
        }
    }

    public void logp(Level level, String sourceClass, String sourceMethod, String msg,
            Object param1) {
        if (isLoggable(level)) {
            LogRecord record = sourced(new LogRecord(level, msg), sourceClass, sourceMethod);
            record.setParameters(new Object[] { param1 });
            doLog(record);
        }
    }

    public void logp(Level level, String sourceClass, String sourceMethod, String msg,
            Object[] params) {
        if (isLoggable(level)) {
            LogRecord record = sourced(new LogRecord(level, msg), sourceClass, sourceMethod);
            record.setParameters(params);
            doLog(record);
        }
    }

    public void logp(Level level, String sourceClass, String sourceMethod, String msg,
            Throwable thrown) {
        if (isLoggable(level)) {
            LogRecord record = sourced(new LogRecord(level, msg), sourceClass, sourceMethod);
            record.setThrown(thrown);
            doLog(record);
        }
    }

    public void logp(Level level, String sourceClass, String sourceMethod, Throwable thrown,
            Supplier<String> msgSupplier) {
        if (isLoggable(level)) {
            LogRecord record = sourced(new LogRecord(level, msgSupplier.get()), sourceClass,
                    sourceMethod);
            record.setThrown(thrown);
            doLog(record);
        }
    }

    private static LogRecord sourced(LogRecord record, String sourceClass, String sourceMethod) {
        record.setSourceClassName(sourceClass);
        record.setSourceMethodName(sourceMethod);
        return record;
    }

    public void entering(String sourceClass, String sourceMethod) {
        logp(Level.FINER, sourceClass, sourceMethod, "ENTRY");
    }

    public void entering(String sourceClass, String sourceMethod, Object param1) {
        logp(Level.FINER, sourceClass, sourceMethod, "ENTRY {0}", param1);
    }

    /** Logs {@code ENTRY} followed by a placeholder for each parameter. */
    public void entering(String sourceClass, String sourceMethod, Object[] params) {
        // Without parameters there is no message to build, and logp makes the level check.
        if (params == null) {
            logp(Level.FINER, sourceClass, sourceMethod, "ENTRY");
            return;
        }
        if (!isLoggable(Level.FINER)) {
            return;
        }
        StringBuilder message = new StringBuilder("ENTRY");
        for (int i = 0; i < params.length; i++) {
            message.append(" {").append(i).append('}');
        }
        logp(Level.FINER, sourceClass, sourceMethod, message.toString(), params);
    }

    public void exiting(String sourceClass, String sourceMethod) {
        logp(Level.FINER, sourceClass, sourceMethod, "RETURN");
    }

    public void exiting(String sourceClass, String sourceMethod, Object result) {
        logp(Level.FINER, sourceClass, sourceMethod, "RETURN {0}", result);
    }

    public void throwing(String sourceClass, String sourceMethod, Throwable thrown) {
        logp(Level.FINER, sourceClass, sourceMethod, "THROW", thrown);
    }

    public void severe(String msg) {
        log(Level.SEVERE, msg);
    }

    public void warning(String msg) {
        log(Level.WARNING, msg);
    }

    public void info(String msg) {
        log(Level.INFO, msg);
    }

    public void config(String msg) {
        log(Level.CONFIG, msg);
    }

    public void fine(String msg) {
        log(Level.FINE, msg);
    }

    public void finer(String msg) {
        log(Level.FINER, msg);
    }

    public void finest(String msg) {
        log(Level.FINEST, msg);
    }

    public void severe(Supplier<String> msgSupplier) {
        log(Level.SEVERE, msgSupplier);
    }

    public void warning(Supplier<String> msgSupplier) {
        log(Level.WARNING, msgSupplier);
    }

    public void info(Supplier<String> msgSupplier) {
        log(Level.INFO, msgSupplier);
    }

    public void config(Supplier<String> msgSupplier) {
        log(Level.CONFIG, msgSupplier);
    }

    public void fine(Supplier<String> msgSupplier) {
        log(Level.FINE, msgSupplier);
    }

    public void finer(Supplier<String> msgSupplier) {
        log(Level.FINER, msgSupplier);
    }

    public void finest(Supplier<String> msgSupplier) {
        log(Level.FINEST, msgSupplier);
    }

    /** Sets this logger's level; {@code null} inherits the parent's. */
    public void setLevel(Level newLevel) throws SecurityException {
        level = newLevel;
    }

    public Level getLevel() {
        return level;
    }

    /** Whether {@code level} reaches the effective level, which must not be {@code OFF}. */
    public boolean isLoggable(Level level) {
        int effective = Level.INFO.intValue();
        for (Logger logger = this; logger != null; logger = logger.parent) {
            if (logger.level != null) {
                effective = logger.level.intValue();
                break;
            }
        }
        return level.intValue() >= effective && effective != Level.OFF.intValue();
    }

    public void setFilter(Filter newFilter) throws SecurityException {
        filter = newFilter;
    }

    public Filter getFilter() {
        return filter;
    }

    public String getName() {
        return name;
    }

    public void addHandler(Handler handler) throws SecurityException {
        ownHandlers().add(Objects.requireNonNull(handler));
        closeAtEnd(this);
    }

    // Only the loggers that have a name in the hierarchy are closed (fixture LoggingShutdown).
    private static void closeAtEnd(Logger logger) {
        synchronized (registry) {
            if (!closingAtEnd && loggers.get(logger.name) == logger) {
                closingAtEnd = true;
                ShutdownHooks.atEnd(Logger::closeHandlers);
            }
        }
    }

    /**
     * What {@code LogManager.reset} documents, at the end of the program: every named logger's
     * handlers are removed and closed, and its level is unset, {@code INFO} for the root. What a
     * {@code close} throws is dropped (fixture LoggingShutdown).
     */
    private static void closeHandlers() {
        // Set before the first close: a close that logs reaches the root logger, which gets no
        // console handler once it is reset (fixtures LoggingShutdown, LoggingShutdownThreads).
        consoleAdded = true;
        for (Logger logger : named()) {
            for (Handler handler : logger.handlers.toArray(new Handler[0])) {
                logger.drop(handler);
                try {
                    handler.close();
                } catch (Throwable ignored) {
                    // The next handler is closed all the same.
                }
            }
            logger.level = logger == root ? Level.INFO : null;
        }
    }

    // A copy, root first, made under the lock that getLogger changes the map under.
    private static List<Logger> named() {
        synchronized (registry) {
            List<Logger> named = new ArrayList<>();
            named.add(root);
            for (Logger logger : loggers.values()) {
                if (logger != root) {
                    named.add(logger);
                }
            }
            return named;
        }
    }

    /** Removes this very handler, without asking its {@code equals}. */
    private void drop(Handler handler) {
        for (int i = 0; i < handlers.size(); i++) {
            if (handlers.get(i) == handler) {
                handlers.remove(i);
                return;
            }
        }
    }

    public void removeHandler(Handler handler) throws SecurityException {
        ownHandlers().remove(handler);
    }

    public Handler[] getHandlers() {
        return ownHandlers().toArray(new Handler[0]);
    }

    /**
     * {@code handlers}, after giving the root logger its console handler. Making the handler can
     * wait for a class initialization and so switch threads, so the flag is checked again after.
     */
    private List<Handler> ownHandlers() {
        if (this == root && !consoleAdded) {
            Handler console = new ConsoleHandler();
            if (!consoleAdded) {
                consoleAdded = true;
                handlers.add(console);
            }
        }
        return handlers;
    }

    public void setUseParentHandlers(boolean useParentHandlers) {
        this.useParentHandlers = useParentHandlers;
    }

    public boolean getUseParentHandlers() {
        return useParentHandlers;
    }

    public Logger getParent() {
        return parent;
    }

    public void setParent(Logger parent) {
        this.parent = Objects.requireNonNull(parent);
    }
}
