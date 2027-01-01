package us.nusun.tack.example.tool;

final class BrowserGuidance {
    private BrowserGuidance() {}

    static final String COVERAGE = """
            Scope assertions to the changed view. Could the original page pass unchanged?
            Operate the promised control and verify the effect within the promised steps.
            A visible button alone proves availability. Injected forms and API calls can set up
            fixtures but cannot prove a browser journey. Report missing or disabled controls.
            """;

    static final String VISIT = """
            For a browser journey use sandbox_exec and a headless browser against the live HTTPS Route.
            Reuse /sandbox/ui or create it. If missing dependencies, run this there as one command:
            npm install --fetch-retries=1 --fetch-timeout=25000 --ignore-scripts --no-audit --no-fund puppeteer-core@23.11.1 @sparticuz/chromium@131.0.1
            The image lacks NSS. From the
            FIRST launch use AWS_EXECUTION_ENV=AWS_Lambda_nodejs22.x node test.cjs to select
            this package's bundled AL2023 native libraries. In test.cjs use
            const p=require('puppeteer-core'), c=require('@sparticuz/chromium'); inside async use
            const browser=await p.launch({executablePath:await c.executablePath(),args:c.args.filter(
            a=>!a.startsWith('--disable-web-security')).concat(process.env.HTTPS_PROXY ?
            ['--proxy-server='+process.env.HTTPS_PROXY] : []),headless:true,pipe:true}).
            Keep requests on the application Route. Verify the exact HTTPS URL with curl -fsS
            first. If the page is still a starter, return the pending implementation or rollout.
            Do not sleep or poll inside sandbox_exec. If Chromium alone reports ERR_CERT_AUTHORITY_INVALID behind OpenShell,
            verify the issuer is the OpenShell Sandbox CA. For this browser session only,
            derive its public key pin from the mounted CA, never from the remote server:
            openssl x509 -in /run/openshell-supervisor-ca/material/ca.crt -pubkey -noout |
              openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | openssl enc -base64
            Append --ignore-certificate-errors-spki-list=<that pin> to the Chromium args.
            Never use a blanket certificate exception. Record use of this scoped exception.
            Use browser.newPage(), record response URLs/status and page errors. Start at the user
            entry page. Follow links, type and tap as a user would. Avoid DOM writes and
            scripted element clicks that bypass user input. Check the rendered result and count
            every required interaction, including repeated entry, against the promised journey.
            A direct URL can diagnose a broken link but cannot prove navigation. Close the browser.
            """;

    static final String JOURNEY = VISIT + """
            Arm waitForResponse for the specific method and
            URL before clicking. Read Puppeteer HTTPResponse with await response.json() or
            await response.text() directly. There is no response.clone(). Surface read errors.
            Wait for the resulting visible ID and state in the relevant row. Exercise repeat actions
            and interrupted sessions. For withheld data check what the
            client actually receives, including initial HTML, scripts, storage and response bodies.
            A hidden control or absent field in one API response cannot establish that boundary.
            Assert the specific forbidden data is absent, and fail an unreadable or empty capture.
            Use separate launches for isolated devices. After a refresh find controls again in the
            current row. Keep the normal browser journey separate from an HTTP race test.
            Network idle or a stale success message cannot prove the action. Inspect the
            rendered page for selectors. No mocked responses or direct API
            substitutes. If blocked preserve the browser error and identify the unverified step.
            """;
}
