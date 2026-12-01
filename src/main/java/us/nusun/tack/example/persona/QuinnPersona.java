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
public class QuinnPersona implements PersonaProvider {
    public static final String ID = "software-team/quinn";

    private final PersonaAccounts.Account account;
    private final String openShiftToken;

    public QuinnPersona(PersonaAccounts accounts,
                         @ConfigProperty(name = "agent.tool.mcp.openshift.token") String openShiftToken) {
        this.openShiftToken = openShiftToken;
        this.account = accounts.accounts().get("quinn");
    }

    @Override
    public List<Persona> personas() {
        return List.of(persona());
    }

    public Persona persona() {
        return Persona.builder(ID)
                .name("Quinn")
                .email(account.email().orElse(""))
                .description("Quality engineer persona who builds system-level behavioral evidence for product epics.")
                .trait("treats tests as engineered product evidence rather than ceremonial review")
                .trait("works from epic acceptance intent and reports ambiguity back to the Product Owner")
                .trait("implements durable system behavior tests in the system repository")
                .trait("works directly with developers when failures or testability gaps need engineering changes")
                .trait("distinguishes product ambiguity, implementation defects, architecture issues, and test defects")
                .label("QA")
                .color("38;2;196;153;255")
                .identity("mattermost", account.token("mattermost"), "@qa-agent")
                .identity("gitea", account.token("gitea"), "qa-agent")
                .identity("kaneo", account.token("kaneo"), account.email().orElse(""))
                .identity(DeveloperHubToolProfile.SERVER, account.token(DeveloperHubToolProfile.SERVER), account.email().orElse(""))
                .identity(OpenShiftObservationToolProfile.SERVER, openShiftToken, "tack-observer")
                .build();
    }
}
