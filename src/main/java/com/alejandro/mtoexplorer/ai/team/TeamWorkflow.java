package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.ModelFailures;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.agent.ErrorContext;
import dev.langchain4j.agentic.agent.ErrorRecoveryResult;
import dev.langchain4j.agentic.declarative.ActivationCondition;
import dev.langchain4j.agentic.declarative.ConditionalAgent;
import dev.langchain4j.agentic.declarative.ErrorHandler;
import dev.langchain4j.agentic.declarative.ExitCondition;
import dev.langchain4j.agentic.declarative.LoopAgent;
import dev.langchain4j.agentic.declarative.Output;
import dev.langchain4j.agentic.declarative.SequenceAgent;
import dev.langchain4j.agentic.scope.AgenticScope;
import dev.langchain4j.service.Result;
import org.jboss.logging.Logger;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * El flujo del equipo: si la pregunta sigue a otras, el {@link Interpreter} la completa; el {@link Coordinator}
 * hace el plan, los especialistas hacen sus encargos <b>de uno en uno</b> y en el orden del plan, y el {@link
 * Writer} une lo que han encontrado. Después, {@link Check} compara la respuesta con los datos y, si no cuadra,
 * el {@link Corrector} la escribe otra vez. Aquí no hay modelo: quién va detrás de quién lo decide este código.
 *
 * <p>Los agentes no se llaman entre ellos. Cada uno deja su resultado en el {@code AgenticScope} con el nombre
 * de su {@code outputKey}, y el que tenga un parámetro con ese nombre lo recibe. Un parámetro que nadie ha
 * dejado no llega a null: es una excepción. Por eso lo que puede faltar se lee del {@code AgenticScope}.
 */
public interface TeamWorkflow {

    Logger LOG = Logger.getLogger(TeamWorkflow.class);

    @SequenceAgent(outputKey = "answer",
            subAgents = {IfItFollowsAnother.class, Settle.class, Coordinator.class, IfThereIsWork.class,
                    IfThereIsSomethingToJoin.class, Check.class, IfSomethingIsWrong.class})
    TeamAnswer run(String asked, Turn previous);

    @Output
    static TeamAnswer answer(String question, Review review, AgenticScope scope) {
        List<Finding> findings = findings(scope);
        return new TeamAnswer(question, review.text(), warning(review, findings), findings);
    }

    private static String warning(Review review, List<Finding> findings) {
        String missing = findings.stream().anyMatch(Finding::isMissing)
                ? "Una parte de la pregunta se ha quedado sin averiguar." : null;
        String unchecked = findings.stream().allMatch(Finding::isMissing) ? null : review.warning();
        String all = Stream.of(missing, unchecked).filter(Objects::nonNull).collect(Collectors.joining(" "));
        return all.isEmpty() ? null : all;
    }

    /**
     * Qué se salva si falla un agente. Se llama en cada nivel del flujo por el que sube la excepción, con el nombre
     * del agente de ese nivel: por eso los especialistas y el corrector tienen uno propio, y no el de su método.
     */
    @ErrorHandler
    static ErrorRecoveryResult recover(ErrorContext error) {
        Throwable cause = TeamGate.unwrap(error.exception());
        if (Specialist.isNamed(error.agentName()) && !ModelFailures.isFromTheModel(cause)) {
            // Lo normal: ha hecho más consultas seguidas de las que deja la extensión. Lo de los demás vale.
            LOG.warnf("El especialista %s no ha podido con su encargo: %s", error.agentName(), cause);
            return ErrorRecoveryResult.result(Result.builder().content(Finding.NOTHING).toolExecutions(List.of()).build());
        }
        if (Corrector.NAME.equals(error.agentName())) {
            LOG.warnf("No se ha podido corregir la respuesta: %s", cause);
            error.agenticScope().writeState(Correction.GIVEN_UP, true);
            return ErrorRecoveryResult.result(((Review) error.agenticScope().readState("review")).text());
        }
        return ErrorRecoveryResult.throwException();
    }

    private static List<Finding> findings(AgenticScope scope) {
        return scope.readState("findings", List.of());
    }

    /**
     * La primera pregunta de una conversación no se apoya en nada, y un "gracias" tampoco: sin nada que completar,
     * el modelo repite la pregunta anterior.
     */
    interface IfItFollowsAnother {

        Pattern COURTESY = Pattern.compile("(?:\\P{L}*\\b(?:hola|buen[oa]s|d[ií]as|tardes|noches|muchas|gracias|vale|ok|"
                + "perfecto|genial|adi[oó]s|hasta|luego)\\b)+\\P{L}*", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

        @ConditionalAgent(outputKey = "interpretation", subAgents = Interpreter.class)
        Interpretation interpret(String asked, Turn previous);

        @ActivationCondition(Interpreter.class)
        static boolean followsAnother(String asked, Turn previous) {
            return previous != Turn.NONE && !COURTESY.matcher(asked).matches();
        }
    }

    /**
     * Decide qué pregunta se contesta. La que ha escrito el modelo, solo si la del usuario no se entiende sola:
     * al copiar una pregunta, un modelo le cambia matices.
     */
    final class Settle {

        private Settle() {
        }

        @Agent(description = "Decide qué pregunta se contesta", outputKey = "question")
        public static String settle(String asked, AgenticScope scope) {
            Interpretation interpretation = scope.readState("interpretation", new Interpretation(false, asked));
            return interpretation.dependsOnPrevious() ? interpretation.question() : asked;
        }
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

        /** O uno solo, si el especialista ha repetido el JSON de su herramienta en vez de contestar. */
        @ActivationCondition(Writer.class)
        static boolean thereIsSomethingToWrite(AgenticScope scope) {
            List<Finding> findings = findings(scope);
            return findings.size() > 1 || findings.size() == 1 && FactCheck.isRaw(findings.getFirst().text());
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
        Result<String> investigate(Briefing briefing);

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
        public static List<Finding> writeDown(Briefing briefing, Result<String> found, AgenticScope scope) {
            return Stream.concat(findings(scope).stream(),
                    Stream.of(Finding.of(briefing, found))).toList();
        }
    }

    /**
     * Comprueba la respuesta que haya: la del redactor o la del corrector ({@code text}) o, si no ha hecho falta
     * ninguno, lo que ha contestado el único especialista.
     */
    final class Check {

        private Check() {
        }

        @Agent(description = "Comprueba que lo que dice la respuesta está en los datos", outputKey = "review")
        public static Review check(String question, AgenticScope scope) {
            List<Finding> findings = findings(scope);
            String text = findings.isEmpty() ? TeamAnswer.OFF_TOPIC
                    : scope.readState("text", findings.getFirst().text());
            return Review.of(question, text, findings);
        }
    }

    interface IfSomethingIsWrong {

        @ConditionalAgent(outputKey = "review", subAgents = Correction.class)
        Review correct(Review review);

        @ActivationCondition(Correction.class)
        static boolean canBeCorrected(Review review) {
            return review.canBeCorrected();
        }
    }

    /** Aquí {@code maxIterations} sí es el límite que se quiere: lo que quede mal tras dos vueltas, se avisa. */
    interface Correction {

        /** El corrector ha fallado: una segunda vuelta sería esperar otra vez a quien no contesta. */
        String GIVEN_UP = "givenUp";

        @LoopAgent(outputKey = "review", maxIterations = 2, subAgents = {Corrector.class, Check.class})
        Review work(Review review);

        @ExitCondition(testExitAtLoopEnd = true, description = "todo lo que dice la respuesta está en los datos")
        static boolean nothingToCorrect(Review review, AgenticScope scope) {
            return !review.canBeCorrected() || scope.readState(GIVEN_UP, false);
        }
    }
}
