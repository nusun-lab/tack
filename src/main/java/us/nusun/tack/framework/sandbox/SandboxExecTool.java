package us.nusun.tack.framework.sandbox;

import static us.nusun.tack.framework.logging.LogTokens.abbreviateToolValue;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.AiServiceTool;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolService;

import us.nusun.tack.framework.logging.LogTokens;
import us.nusun.tack.framework.persona.Persona;

import java.util.HashMap;

public final class SandboxExecTool {
    private static final String EXIT_CODE = "tack.sandbox.exitCode";

    private final OpenShellGrpcClient openshell;
    private final String sandboxName;
    private final Persona persona;
    private final LogTokens logTokens;

    SandboxExecTool(OpenShellGrpcClient openshell, String sandboxName, Persona persona, LogTokens logTokens) {
        this.openshell = openshell;
        this.sandboxName = sandboxName;
        this.persona = persona;
        this.logTokens = logTokens;
    }

    // LangChain4j carries attributes into chat memory, but drops the typed return value.
    public AiServiceTool asTool() {
        var tool = ToolService.findTools(this).getFirst();
        var delegate = tool.toolExecutor();
        return tool.toBuilder().toolExecutor(new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                return delegate.execute(request, memoryId);
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                var result = delegate.executeWithContext(request, context);
                if (!(result.result() instanceof OpenShellGrpcClient.SandboxExecResult command)) return result;
                var attributes = new HashMap<>(result.attributes());
                attributes.put(EXIT_CODE, command.exitCode());
                return result.toBuilder().attributes(attributes).build();
            }
        }).build();
    }

    public static Integer exitCode(ToolExecutionResultMessage result) {
        return result.attributes().get(EXIT_CODE) instanceof Integer exit ? exit : null;
    }

    @Tool("Execute a shell command in this persona's persistent OpenShell sandbox for repository inspection, edits, builds and tests. "
            + "Git authentication and commit identity may be preconfigured. Use ordinary Git commands and preserve any configured identity. "
            + "If access or identity is missing, inspect the configuration without exposing credentials and report the issue. "
            + "The sandbox persists across AgentRuns for this persona within the mission.")
    public OpenShellGrpcClient.SandboxExecResult sandbox_exec(
            @P("Command for /bin/sh -lc with pipefail where supported. For build or test evidence preserve the command's exit status, including when filtering output.") String command,
            @P("Working directory inside the sandbox. Use /sandbox until a repository has been cloned, then use the repository directory.") String workdir) {
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("sandbox_exec requires a command");
        }
        String effectiveWorkdir = workdir == null || workdir.isBlank() ? "/sandbox" : workdir;
        logTokens.printTool(persona, "TOOL sandbox_exec REQUEST command=" + abbreviateToolValue(command) + " workdir=" + abbreviateToolValue(effectiveWorkdir));
        try {
            OpenShellGrpcClient.SandboxExecResult result = openshell.exec(sandboxName, command, effectiveWorkdir);
            logTokens.printTool(persona, "TOOL sandbox_exec RESPONSE exitCode=" + result.exitCode()
                    + " stdout=" + abbreviateToolValue(result.stdout())
                    + " stderr=" + abbreviateToolValue(result.stderr()));
            return result;
        } catch (RuntimeException e) {
            logTokens.printTool(persona, "TOOL sandbox_exec ERROR " + abbreviateToolValue(e.getMessage()));
            throw e;
        }
    }

}
