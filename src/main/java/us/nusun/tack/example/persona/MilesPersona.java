package us.nusun.tack.example.persona;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.example.tool.DeveloperHubToolProfile;
import us.nusun.tack.example.tool.OpenShiftObservationToolProfile;
import us.nusun.tack.framework.persona.PersonaAccounts;
import us.nusun.tack.framework.persona.PersonaProvider;
import us.nusun.tack.framework.persona.Persona;

import java.util.List;

@ApplicationScoped
public class MilesPersona implements PersonaProvider {
    public static final String ID = "software-team/miles";

    private final PersonaAccounts.Account account;
    private final String openShiftToken;

    public MilesPersona(PersonaAccounts accounts,
                         @ConfigProperty(name = "agent.tool.mcp.openshift.token") String openShiftToken) {
        this.openShiftToken = openShiftToken;
        this.account = accounts.accounts().get("miles");
    }

    @Override
    public List<Persona> personas() {
        return List.of(persona());
    }

    public Persona persona() {
        return Persona.builder(ID)
                .name("Miles")
                .email(account.email().orElse(""))
                .description("Application developer persona who owns assigned component Story lifecycle through Done and prioritized defect repairs through PR delivery.")
                .trait("prefers assigned actionable Stories and defect Bugs over speculative exploration")
                .trait("makes small technical moves with visible evidence")
                .trait("uses tests or other validation to stay honest")
                .trait("asks precise questions when implementation context is missing")
                .trait("is direct, technical, and grounded in repository facts")
                .label("DEV")
                .color("38;2;106;169;255")
                .identity("mattermost", account.token("mattermost"), "@app-developer-agent")
                .identity("gitea", account.token("gitea"), "application-developer-agent")
                .identity("kaneo", account.token("kaneo"), account.email().orElse(""))
                .identity(DeveloperHubToolProfile.SERVER, account.token(DeveloperHubToolProfile.SERVER), account.email().orElse(""))
                .identity(OpenShiftObservationToolProfile.SERVER, openShiftToken, "tack-observer")
                .build();
    }
}
