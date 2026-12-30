package us.nusun.tack.framework.workspace;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.model.rest.RestBindingMode;
import us.nusun.tack.framework.run.MissionRequest;

@ApplicationScoped
public class HttpApiRoute extends RouteBuilder {
    private final WorkspaceWriteAuthorization authorization;

    public HttpApiRoute(WorkspaceWriteAuthorization authorization) {
        this.authorization = authorization;
    }

    @Override
    public void configure() {
        restConfiguration()
                .component("platform-http")
                .bindingMode(RestBindingMode.json)
                .dataFormatProperty("autoDiscoverObjectMapper", "true")
                .dataFormatProperty("prettyPrint", "true");

        rest("/missions")
                .skipBindingOnErrorCode(false)
                .produces("application/json")
                .consumes("application/json")
                .post()
                    .type(MissionRequest.class)
                    .to("direct:authorize-mission-submission");

        rest("/workspace/reset")
                .produces("application/json")
                .post()
                    .to("direct:authorize-workspace-reset");

        rest("/workspace/profile")
                .produces("application/json")
                .get()
                    .to("direct:workspace-profile");

        rest("/workspace/view")
                .produces("application/json")
                .get()
                    .to("direct:workspace-view");

        authorizeWrite("direct:authorize-mission-submission", "direct:submit-mission");
        authorizeWrite("direct:authorize-workspace-reset", "direct:perform-llm-reset");
    }

    private void authorizeWrite(String input, String output) {
        from(input)
                .choice()
                    .when(method(authorization, "permits"))
                        .removeHeader("Authorization")
                        .to(output)
                    .otherwise()
                        .setHeader(Exchange.HTTP_RESPONSE_CODE, constant(401))
                        .setBody(constant((Object) null))
                .end();
    }
}
