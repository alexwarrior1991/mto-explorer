package com.alejandro.mtoexplorer.jobs;

import io.quarkus.scheduler.FailedExecution;
import io.quarkus.scheduler.ScheduledExecution;
import io.quarkus.scheduler.SkippedExecution;
import io.quarkus.scheduler.SuccessfulExecution;
import io.quarkus.scheduler.Trigger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Los eventos del Scheduler, construidos a mano: así se prueba el observador sin esperar a una tarea. */
class JobMonitorTest {

    private final JobMonitor monitor = new JobMonitor();

    @Test
    void remembersOnlyTheLastRunOfEachJob() {
        ScheduledExecution execution = execution("master-watch");

        monitor.onSuccess(new SuccessfulExecution(execution));
        assertEquals(JobRun.Outcome.SUCCEEDED, monitor.lastRun("master-watch").orElseThrow().outcome());

        monitor.onFailure(new FailedExecution(execution, new IllegalStateException("Excel corrupto")));
        JobRun last = monitor.lastRun("master-watch").orElseThrow();
        assertEquals(JobRun.Outcome.FAILED, last.outcome());
        assertEquals("Excel corrupto", last.detail());

        assertTrue(monitor.lastRun("quality-snapshot").isEmpty());
    }

    @Test
    void recordsSkippedRunsWithTheirReason() {
        monitor.onSkip(new SkippedExecution(execution("master-watch"), "sin carpeta de datos"));

        JobRun last = monitor.lastRun("master-watch").orElseThrow();
        assertEquals(JobRun.Outcome.SKIPPED, last.outcome());
        assertEquals("sin carpeta de datos", last.detail());
    }

    private static ScheduledExecution execution(String id) {
        Trigger trigger = mock(Trigger.class);
        when(trigger.getId()).thenReturn(id);
        ScheduledExecution execution = mock(ScheduledExecution.class);
        when(execution.getTrigger()).thenReturn(trigger);
        return execution;
    }
}
