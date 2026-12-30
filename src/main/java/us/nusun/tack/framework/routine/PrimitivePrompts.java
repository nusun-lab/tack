package us.nusun.tack.framework.routine;

import static us.nusun.tack.framework.routine.PrimitiveExecutor.currentRoutine;
import static us.nusun.tack.framework.routine.PrimitiveExecutor.currentRun;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.Exchange;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.persona.Persona;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.routine.PrimitiveExecutor.ActRequest;
import us.nusun.tack.framework.routine.PrimitiveExecutor.CreateRequest;
import us.nusun.tack.framework.routine.PrimitiveExecutor.DecideRequest;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PrimitivePrompts {
    private static String memoryGuidance(ThoughtFrame target) {
        return """
                Write one short paragraph in `content` with Current state and Open conditions.
                It replaces the previous prose. The framework retains verified references separately.
                Fit the whole paragraph in %d characters (about %d tokens). Prioritize current responsibilities,
                blockers, unresolved conditions and next actions. Compress completed history before omitting live work.
                Keep relevant established facts unless new evidence warrants a correction.
                Cite needed references using the exact displayed marker, for example [[ref:3]]. Use labels for new evidence. Never guess numbers.
                Keep locator values out of prose. The separate reference allowance is %d characters.
                """.formatted(target.semanticChars(), target.maxTokens(), target.referenceChars()).strip();
    }

    private final ObjectMapper objectMapper;
    private final PersonaCatalog personas;

    PrimitivePrompts(ObjectMapper objectMapper, PersonaCatalog personas) {
        this.objectMapper = objectMapper;
        this.personas = personas;
    }

    String primitiveSystemPrompt(Exchange exchange, LlmPassType passType) {
        Persona persona = personas.getRequired(currentRun(exchange).personaId());
        return renderPersonaBehavior(persona)
                + switch (passType) {
            case ACTION -> """

                    Complete the current act with targeted tool calls. Use verified context first and gather
                    enough evidence to finish. Stop when the objective is met or an actual blocker is established.
                    Check each result before issuing a call that depends on it. Copy locators verbatim from the
                    latest direct evidence. Follow tool schemas, using {} for parameterless tools. Examples and
                    placeholders are instructional text.
                    """;
            case SYNTHESIS -> """

                    Maintain the thought for the next step. Exact reference values and lists belong outside `content`, even when the thought purpose asks for exact locators. Use displayed reference markers or labels in prose. Evaluate the latest act separately.
                    """;
            case DECISION -> """

                    Contract:
                    - Answer one narrow routine control-flow question.
                    - Use only supplied context; this pass has no tools.
                    - Return only a DecisionResult JSON object.
                    """;
            case CREATION -> """

                    Contract:
                    - Create caller-schema-shaped JSON for the highlighted prompt only.
                    - Use only supplied context; this pass has no tools.
                    - Return only a JSON object matching the caller schema.
                    """;
            case CONSOLIDATION -> """

                    Maintain the parent's working memory using relevant evidence from the child. Exact parent and child reference values and lists belong outside `content`, even when the thought purpose asks for exact locators. Use displayed reference markers or labels in prose.
                    """;
        };
    }

    private String renderPersonaBehavior(Persona persona) {
        return """
                You are %s. %s
                Traits: %s
                """.formatted(
                safeText(persona.name()),
                safeText(persona.description()),
                persona.traits().isEmpty() ? "(none)" : String.join("; ", persona.traits())).strip();
    }

    String renderToolPassPrompt(Exchange exchange, ActRequest request, ToolProfile profile) {
        return """
                %s

                ## Step-Level Context
                - Primitive: act
                - Act id: %s
                - Tool profile: %s

                ### Current thought:
                %s

                ### Ancestor context:
                %s

                ### Tool-profile guidance:
                %s

                %s
                ## Act
                %s

                Report briefly using these lines when applicable:
                Verified / exact locators:
                - Label: `exact value`. Use one bullet per locator and keep display names out of its value.
                Changed: none, or the exact tool name followed by " — " and the confirmed change or new test result.
                Unknown or blocked / next actionable condition:
                """.formatted(
                missionLevelContext(exchange),
                safeText(request.id()),
                safeText(profile.id()),
                renderCurrentThought(ThoughtStack.on(exchange).leaf()),
                renderAncestorThoughts(ThoughtStack.on(exchange).frames()),
                profile.promptGuidance().isBlank() ? "(none)" : profile.promptGuidance(),
                request.decision() == null ? "" : """
                        ### Selected decision
                        %s
                        Use this rationale to select the target within the act objective.
                        """.formatted(asJson(request.decision())),
                safeText(request.prompt()));
    }

    String renderActSynthesisPrompt(Exchange exchange, ActRequest request, ThoughtFrame leaf, String observations,
                                    Instant observedAt, boolean reportedChange) {
        return """
                %s

                ## Step-Level Context
                - Primitive: act synthesis
                - Act id: %s

                ### Thought purpose
                %s

                ### Existing thought
                %s
                %s

                ### Ancestor context
                %s

                ### Act objective
                %s

                ### New observations from the act (%s)
                %s

                Evaluate only the latest act in `summary` (brief evidence), `outcome` (SUCCEEDED, PARTIAL, BLOCKED, NOOP,
                or FAILED), `durableProgress` (true only for a confirmed change or new executed test result in Changed),
                and `confidence` (number from 0 to 1). Successful reads, unchanged state and failed writes are false.
                Act report names a completed tool invocation in Changed: %s. If false, durableProgress is false.
                A nonzero command exit may establish a new test result, but does not confirm a successful command.

                Update the existing thought with relevant new observations according to its purpose. Use ancestor context to interpret them and leave the ancestor's memory in its own frame.
                %s
                Each identifier value must be a single uninterrupted locator. Copy it exactly. Move descriptions, parenthetical notes, status and dates into the label or prose. Separate multiple locators.
                Capture each newly verified, reusable locator in `identifiers`, even if old prose already mentions it. For orientation, check the verified scope, target resource, and acting identity separately. Keep each exact locator needed for later work.
                Copy the complete canonical locator from the source tool result when it has one. Prefer a resource URL or scoped reference over a bare number or name. Keep the repository, project, or namespace association with that locator.
                Attribute reported state to the source that establishes it. A message or comment is evidence of what its author said. A locator’s tool provenance identifies where the framework found it. It does not certify claims about the resource. Verify the underlying state with the authoritative tool when it affects a decision.
                Keep new locator entries in `identifiers`. If old prose conflicts with fresh evidence, use the verified value for capture and drop the unverified copy.
                Return an empty array only when there is no new reusable locator. Omit credentials.
                Use `invalidateIdentifiers` only for existing references superseded or disproved by evidence.
                """.formatted(
                missionLevelContext(exchange),
                safeText(request.id()),
                safeText(leaf.context()),
                safeText(leaf.content()),
                renderIdentifiers(leaf),
                renderAncestorThoughts(ThoughtStack.on(exchange).frames()),
                safeText(request.prompt()),
                observedAt,
                safeText(observations),
                reportedChange,
                memoryGuidance(leaf));
    }

    String renderDecisionPrompt(Exchange exchange, DecideRequest request, List<String> choices) {
        return """
                %s

                ## Step-Level Context
                - Primitive: decide
                - Decision id: %s
                - Allowed answers: %s

                ### Active thoughts:
                %s

                ### Latest step result:
                %s

                ## Decision
                %s

                Choose one allowed answer. A yes requires affirmative evidence. When choosing a focus, prefer actionable
                work. Revisit unchanged or blocked work when new evidence or a different next action warrants it.
                Name the concrete target in reason when the selected action has one.
                Return only result, confidence, and reason.
                """.formatted(
                missionLevelContext(exchange),
                safeText(request.id()),
                String.join(", ", choices),
                renderThoughtFramesForModel(ThoughtStack.on(exchange).frames()),
                renderStepResultForModel(currentRun(exchange).latestStepResult(), ThoughtStack.on(exchange)),
                safeText(request.prompt()));
    }

    String renderCreatePrompt(Exchange exchange, CreateRequest request, String schema) {
        return """
                %s

                ## Step-Level Context
                - Primitive: create
                - Create id: %s

                ### Active thoughts:
                %s

                ## Rules / Execution Guidance
                - Produce only the JSON object requested by the caller schema.
                - Use catalog data only when the create prompt explicitly includes it.
                - Do not add explanatory prose or fields outside the schema.

                ## CREATE PROMPT - PRODUCE THIS NOW
                %s

                ## Caller JSON schema:
                %s
                """.formatted(
                missionLevelContext(exchange),
                safeText(request.id()),
                renderThoughtFramesForModel(ThoughtStack.on(exchange).frames()),
                safeText(request.prompt()),
                schema);
    }

    String renderConsolidationPrompt(Exchange exchange, ThoughtFrame parent, ThoughtFrame child) {
        return """
                %s

                %s
                ## Parent thought
                name: %s
                purpose: %s
                maxTokens: %s
                updatedAt: %s
                existing content:
                %s
                %s

                ## Child thought being exited
                name: %s
                purpose: %s
                maxTokens: %s
                updatedAt: %s
                final content:
                %s
                %s

                Start with the existing parent thought. Incorporate child evidence relevant to the parent's purpose.
                %s
                In `invalidateParentIdentifiers` retire obsolete or superseded parent entries.
                In `excludeChildIdentifiers` omit child entries unnecessary for the parent's remaining work.
                Return empty arrays when none apply. Use integers in the arrays and omit internal thought identifiers.
                """.formatted(
                missionLevelContext(exchange),
                renderAncestorReferences(ThoughtStack.on(exchange).frames()),
                safeText(parent.name()),
                safeText(parent.context()),
                parent.maxTokens(),
                parent.updatedAt(),
                safeText(parent.content()),
                renderIdentifiers(parent),
                safeText(child.name()),
                safeText(child.context()),
                child.maxTokens(),
                child.updatedAt(),
                safeText(child.content()), renderIdentifiers(child), memoryGuidance(parent));
    }

    private static String renderAncestorReferences(List<ThoughtFrame> frames) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < frames.size() - 2; i++) {
            out.append(renderIdentifiers(frames.get(i)));
        }
        return out.isEmpty() ? "" : "### Inherited references (read only)\n" + out;
    }

    private String missionLevelContext(Exchange exchange) {
        Mission mission = exchange.getProperty("mission", Mission.class);
        return """
                ## Mission-Level Context
                Mission ID: %s
                ### Mission:
                %s

                ### Agent-run input:
                %s

                ### Routine context:
                %s
                [[ref:?]] marks an unavailable reference. Verify it before use.""".formatted(
                mission == null ? "(none)" : safeText(mission.id()),
                mission == null ? "(none)" : safeText(mission.goal()),
                renderAgentRunInput(currentRun(exchange)),
                renderRoutineSummary(currentRoutine(exchange))) + pendingObservations(exchange);
    }

    private static String pendingObservations(Exchange exchange) {
        String pending = ThoughtStack.on(exchange).deferredContext();
        if (pending.isBlank()) {
            return "";
        }
        return "\n\n### Observations awaiting working-memory recovery\n"
                + "The previous thought is unchanged. Use these newer observations as well. Verify uncertain outcomes "
                + "before repeating an external operation. Incorporate relevant observations in the next memory update.\n"
                + pending;
    }

    private String renderCurrentThought(ThoughtFrame frame) {
        if (frame == null) {
            return "(none)";
        }
        return """
                name: %s
                purpose: %s
                maxTokens: %s
                updatedAt: %s
                content: %s
                %s
                """.formatted(
                safeText(frame.name()),
                safeText(frame.context()),
                frame.maxTokens(),
                frame.updatedAt(),
                safeText(frame.content()), renderIdentifiers(frame)).strip();
    }

    private String renderAncestorThoughts(List<ThoughtFrame> frames) {
        if (frames.size() <= 1) {
            return "(none)";
        }
        return renderThoughtFramesForModel(frames.subList(0, frames.size() - 1));
    }

    private String renderThoughtFramesForModel(List<ThoughtFrame> frames) {
        if (frames == null || frames.isEmpty()) {
            return "(none)";
        }
        StringBuilder out = new StringBuilder();
        for (ThoughtFrame frame : frames) {
            out.append("- name: ").append(safeText(frame.name())).append('\n');
            out.append("  purpose: ").append(safeText(frame.context())).append('\n');
            out.append("  maxTokens: ").append(frame.maxTokens()).append('\n');
            out.append("  updatedAt: ").append(frame.updatedAt()).append('\n');
            out.append("  content: ").append(safeText(frame.content())).append('\n');
            out.append(renderIdentifiers(frame));
        }
        return out.toString();
    }

    private static String renderIdentifiers(ThoughtFrame frame) {
        if (frame.identifiers().isEmpty()) {
            return "";
        }
        return "Verified references:\n" + String.join("\n",
                frame.identifiers().stream().map(ThoughtFrame.Identifier::display).toList()) + "\n";
    }

    private String renderStepResultForModel(StepResult result, ThoughtStack stack) {
        if (result == null) {
            return "null";
        }
        LinkedHashMap<String, Object> compact = new LinkedHashMap<>();
        compact.put("actId", result.actId());
        compact.put("summary", ThoughtBudget.visibleSummary(result.summary(), stack.frames()));
        compact.put("outcome", result.outcome());
        compact.put("durableProgress", result.durableProgress());
        compact.put("confidence", result.confidence());
        return asJson(compact);
    }

    private String renderAgentRunInput(AgentRun run) {
        var input = run.input();
        return input == null ? "(empty)" : asJson(input);
    }

    private static String renderRoutineSummary(RoutineDefinition routine) {
        StringBuilder out = new StringBuilder();
        out.append("id: ").append(safeText(routine.id()));
        if (routine.name() != null && !routine.name().isBlank()) {
            out.append("\nname: ").append(safeText(routine.name()));
        }
        String description = compact(routine.description());
        if (description != null && description.length() <= 240) {
            out.append("\ndescription: ").append(description);
        }
        return out.toString();
    }

    private String asJson(Object value) {
        if (value == null) return "null";
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private static String safeText(String value) {
        return value == null || value.isBlank() ? "(none)" : value.strip();
    }

    private static String compact(String value) {
        if (value == null || value.isBlank()) return null;
        return value.strip().replaceAll("\\s+", " ");
    }

}
