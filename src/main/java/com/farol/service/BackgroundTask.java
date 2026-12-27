package com.farol.service;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Roda tarefas lentas fora da thread de agendamento, sem sobrepor duas execuções da mesma tarefa. */
final class BackgroundTask {

    private static final Logger log = LoggerFactory.getLogger(BackgroundTask.class);

    private final AtomicBoolean running = new AtomicBoolean();
    private final String name;
    private final Runnable task;

    BackgroundTask(String name, Runnable task) {
        this.name = name;
        this.task = task;
    }

    void trigger() {
        if (!running.compareAndSet(false, true)) {
            return; // a execução anterior ainda não terminou
        }
        Thread.ofVirtual().name(name).start(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.error("Falha na tarefa {}", name, e);
            } finally {
                running.set(false);
            }
        });
    }
}
