package com.alejandro.mtoexplorer.ai.team;

import dev.langchain4j.agentic.declarative.ActivationCondition;
import dev.langchain4j.agentic.declarative.ConditionalAgent;
import dev.langchain4j.agentic.declarative.SequenceAgent;
import dev.langchain4j.agentic.scope.ResultWithAgenticScope;

/**
 * El flujo del equipo: el {@link Coordinator} hace el plan y después trabajan, <b>de uno en uno</b>, los
 * especialistas que aparecen en él. Aquí no hay modelo: quién va detrás de quién lo decide este código.
 *
 * <p>Cada especialista tiene su propio paso condicional. Los tres en un solo {@code @ConditionalAgent} sería
 * más corto, pero cuando se cumplen dos condiciones los lanza <b>en paralelo</b>, en hilos que no son de
 * Quarkus: con un modelo en local compiten por la misma CPU, y sus herramientas se quedan sin el contexto de
 * la petición (y sin su traza).
 */
public interface TeamWorkflow {

    /** Lo que ha encontrado cada uno queda en el {@code AgenticScope}, con el nombre de su {@code outputKey}. */
    @SequenceAgent(outputKey = "plan",
            subAgents = {Coordinator.class, ProfileStep.class, SectioningStep.class, CatalogStep.class})
    ResultWithAgenticScope<Plan> run(String question);

    interface ProfileStep {

        @ConditionalAgent(outputKey = "profileFindings", subAgents = ProfileSpecialist.class)
        String askProfiles(Plan plan);

        @ActivationCondition(ProfileSpecialist.class)
        static boolean isNeeded(Plan plan) {
            return plan.needs(Specialist.PROFILES);
        }
    }

    interface SectioningStep {

        @ConditionalAgent(outputKey = "sectioningFindings", subAgents = SectioningSpecialist.class)
        String askSectioning(Plan plan);

        @ActivationCondition(SectioningSpecialist.class)
        static boolean isNeeded(Plan plan) {
            return plan.needs(Specialist.SECTIONING);
        }
    }

    interface CatalogStep {

        @ConditionalAgent(outputKey = "catalogFindings", subAgents = CatalogSpecialist.class)
        String askCatalog(Plan plan);

        @ActivationCondition(CatalogSpecialist.class)
        static boolean isNeeded(Plan plan) {
            return plan.needs(Specialist.CATALOG);
        }
    }
}
