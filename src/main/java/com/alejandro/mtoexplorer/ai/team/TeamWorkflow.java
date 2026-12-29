package com.alejandro.mtoexplorer.ai.team;

import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.declarative.ActivationCondition;
import dev.langchain4j.agentic.declarative.ConditionalAgent;
import dev.langchain4j.agentic.declarative.ExitCondition;
import dev.langchain4j.agentic.declarative.LoopAgent;
import dev.langchain4j.agentic.declarative.Output;
import dev.langchain4j.agentic.declarative.SequenceAgent;
import dev.langchain4j.agentic.scope.AgenticScope;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * El flujo del equipo: el {@link Coordinator} hace el plan, los especialistas hacen sus encargos <b>de uno en
 * uno</b> y en el orden del plan, y el {@link Writer} une lo que han encontrado. Aquí no hay modelo: quién va
 * detrás de quién lo decide este código.
 *
 * <p>Los agentes no se llaman entre ellos. Cada uno deja su resultado en el {@code AgenticScope} con el nombre
 * de su {@code outputKey}, y el que tenga un parámetro con ese nombre lo recibe. Un parámetro que nadie ha
 * dejado no llega a null: es una excepción. Por eso lo que puede faltar se lee del {@code AgenticScope}.
 */
public interface TeamWorkflow {

    @SequenceAgent(outputKey = "answer",
            subAgents = {Coordinator.class, IfThereIsWork.class, IfThereIsSomethingToJoin.class})
    TeamAnswer run(String question);

    /** El resultado de la secuencia, según lo que haya hecho falta. */
    @Output
    static TeamAnswer answer(AgenticScope scope) {
        List<Finding> findings = findings(scope);
        return switch (findings.size()) {
            case 0 -> new TeamAnswer(TeamAnswer.OFF_TOPIC, findings);
            case 1 -> new TeamAnswer(findings.getFirst().text(), findings);
            default -> new TeamAnswer((String) scope.readState("text"), findings);
        };
    }

    private static List<Finding> findings(AgenticScope scope) {
        return scope.readState("findings", List.of());
    }

    /** Un bucle mira si ha terminado al final de la vuelta: sin encargos, la primera sobraría. */
    interface IfThereIsWork {

        @ConditionalAgent(outputKey = "findings", subAgents = Investigation.class)
        List<Finding> investigate(Plan plan);

        @ActivationCondition(Investigation.class)
        static boolean thereIsWork(Plan plan) {
            return !plan.tasks().isEmpty();
        }
    }

    interface IfThereIsSomethingToJoin {

        @ConditionalAgent(outputKey = "text", subAgents = Writer.class)
        String join(Plan plan);

        @ActivationCondition(Writer.class)
        static boolean thereAreSeveral(Plan plan) {
            return plan.tasks().size() > 1;
        }
    }

    /**
     * Una vuelta por encargo. {@code maxIterations} corta sin avisar, y la respuesta parecería completa: por eso
     * {@link PlanGuardrail} no deja pasar un plan más largo.
     */
    interface Investigation {

        @LoopAgent(outputKey = "findings", maxIterations = Plan.MAX_TASKS,
                subAgents = {NextTask.class, WhoeverItIsFor.class, WriteDown.class})
        List<Finding> work(Plan plan);

        /** Solo al final de la vuelta: tras {@link NextTask}, en la primera, aún no hay {@code findings}. */
        @ExitCondition(testExitAtLoopEnd = true, description = "todos los encargos están hechos")
        static boolean allDone(Plan plan, List<Finding> findings) {
            return findings.size() == plan.tasks().size();
        }
    }

    /** Un agente puede ser Java: un método estático con {@code @Agent}. El que toca es el primero sin hallazgo. */
    final class NextTask {

        private NextTask() {
        }

        @Agent(description = "Prepara el siguiente encargo del plan", outputKey = "briefing")
        public static Briefing next(String question, Plan plan, AgenticScope scope) {
            List<Finding> done = findings(scope);
            Plan.Assignment next = plan.tasks().get(done.size());
            if (plan.tasks().size() == 1) {
                // Reescribir la pregunta solo sirve para partirla, y al reescribirla se pierden matices.
                return Briefing.of(next.specialist(), question);
            }
            return next.usesPrevious() && !done.isEmpty()
                    ? Briefing.following(next.specialist(), question,
                            done.stream().map(Finding::text).collect(Collectors.joining("\n\n")))
                    : Briefing.of(next.specialist(), next.task());
        }
    }

    /**
     * Las tres condiciones miran lo mismo, así que solo se cumple una. Es importante: con dos ciertas, un
     * {@code @ConditionalAgent} lanza los dos agentes <b>en paralelo</b>, en hilos que no son de Quarkus. Con un
     * modelo en local compiten por la misma CPU, y sus herramientas se quedan sin el contexto de la petición (y
     * sin su traza).
     */
    interface WhoeverItIsFor {

        @ConditionalAgent(outputKey = "found",
                subAgents = {ProfileSpecialist.class, SectioningSpecialist.class, CatalogSpecialist.class})
        String investigate(Briefing briefing);

        @ActivationCondition(ProfileSpecialist.class)
        static boolean isForProfiles(Briefing briefing) {
            return briefing.specialist() == Specialist.PROFILES;
        }

        @ActivationCondition(SectioningSpecialist.class)
        static boolean isForSectioning(Briefing briefing) {
            return briefing.specialist() == Specialist.SECTIONING;
        }

        @ActivationCondition(CatalogSpecialist.class)
        static boolean isForCatalog(Briefing briefing) {
            return briefing.specialist() == Specialist.CATALOG;
        }
    }

    /** Apunta lo encontrado junto al encargo: {@code found} lo pisa la vuelta siguiente. */
    final class WriteDown {

        private WriteDown() {
        }

        @Agent(description = "Apunta lo que ha encontrado el especialista", outputKey = "findings")
        public static List<Finding> writeDown(Briefing briefing, String found, AgenticScope scope) {
            return Stream.concat(findings(scope).stream(),
                    Stream.of(new Finding(briefing.specialist(), briefing.task(), found))).toList();
        }
    }
}
