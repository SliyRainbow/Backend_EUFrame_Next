package com.eypasoft.euframe.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Best-effort side effects run after commit; their transaction and commit failures are isolated. */
@Component
public class AfterCommitSideEffects {
    private static final Logger log = LoggerFactory.getLogger(AfterCommitSideEffects.class);
    private final TransactionTemplate transaction;

    public AfterCommitSideEffects(PlatformTransactionManager transactions) {
        transaction = new TransactionTemplate(transactions);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void run(String operation, Runnable work) {
        Runnable isolated = () -> {
            try { transaction.executeWithoutResult(status -> work.run()); }
            catch (RuntimeException failure) {
                log.warn("Side effect failed operation={} exceptionType={}", operation, failure.getClass().getSimpleName());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive() && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { isolated.run(); }
            });
        } else isolated.run();
    }
}
