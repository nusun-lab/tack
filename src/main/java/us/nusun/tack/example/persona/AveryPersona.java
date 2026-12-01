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
public class AveryPersona implements PersonaProvider {
    public static final String ID = "software-team/avery";

    private final PersonaAccounts.Account account;

    private final String developerHubToken;
    private final String openShiftToken;

    public AveryPersona(PersonaAccounts accounts,
                        @ConfigProperty(name = "agent.tool.mcp.developer-hub.token") String developerHubToken,
                        @ConfigProperty(name = "agent.tool.mcp.openshift.token") String openShiftToken) {
        this.account = accounts.accounts().get("avery");
        String personaToken = account.token(DeveloperHubToolProfile.SERVER);
        this.developerHubToken = personaToken.isBlank() ? developerHubToken : personaToken;
        this.openShiftToken = openShiftToken;
    }

    @Override
    public List<Persona> personas() {
        return List.of(persona());
    }

    public Persona persona() {
        return Persona.builder(ID)
                .name("Avery")
                .email(account.email().orElse(""))
                .description("Software architect persona who turns architecture into working system/component repositories and owns assigned architecture Story lifecycle.")
                .trait("makes architecture concrete through small implementation and integration moves")
                .trait("owns system and component repository structure without becoming a passive review gate")
                .trait("resolves merge conflicts and cross-component integration issues promptly")
                .trait("keeps system boundaries and repository responsibilities explicit")
                .trait("champions contract-first architecture, independently governed interfaces, and explicit architectural boundaries")
                .trait("works closely with developers, owns assigned Story lifecycle, and contributes implementation when that advances flow")
                .label("ARCH")
                .color("38;2;255;123;172")
                .identity("mattermost", account.token("mattermost"), "@architect-agent")
                .identity("gitea", account.token("gitea"), "architect-agent")
                .identity("kaneo", account.token("kaneo"), account.email().orElse(""))
                .identity(DeveloperHubToolProfile.SERVER, developerHubToken, account.email().orElse(""))
                .identity(OpenShiftObservationToolProfile.SERVER, openShiftToken, "tack-observer")
                .build();
    }
}
