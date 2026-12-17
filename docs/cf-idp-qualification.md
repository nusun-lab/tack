# Software-team qualification

The [setup guide](contract-first-idp.md) covers installation. The
[framework](architecture.md) supplies admission, scheduling, model and tool
execution, sandbox lifecycle and workspace projections. The
[example](software-team.md) supplies the six roles, handoffs and criteria for
delivery. Its service accounts and platform access belong to the installation.

## Evidence from the Gitea lab

Only the Director was submitted for `everbell-20261216T223851Z`. The team
planned, provisioned, reviewed and delivered a two-service decoration exchange.
The Product Owner recorded acceptance at 4h03m15s. All six roles completed
by 4h06m28s with no operator intervention, failed role or outstanding request.
The comparable Firlight mission on `2152226` reached acceptance in 3h19m13s.
Everbell took 44m02s longer. Glimmer and Pinevale were stopped during diagnosis
and did not qualify.

| Input | Revision exercised |
| --- | --- |
| Tack | `b052af591673895ad2bbe9205d92a7580f16bf86`, build `tack-ready-b052af5` |
| Tack image | `sha256:9838687e9ce69ef525fad07fc00364b4028d216df5cf528b583f307582c76cc6` |
| Lab platform | `16b6b04ca8530198864a2eba0c9080ae58c85239` |
| Templates | `ebf0289b6fe7c27c8c8924db89f03fd2172c66f2` with site publisher `a89a4eeb512da9f52b6e927bd8498f820128e458` |
| Charts | `2e337bf66e7822e11ce0f3d67dc217360c7fcffe` with site-specific delivery settings |

The reviewed Listings and Exchanges contracts matched the Registry content at
`7b93cc11015c11cba91f465bded57543c8410946` and
`1b439a97b03207b0022b3ca64eb46e87f1dd1522` respectively.

| Service | Implementation and build | Ready digest |
| --- | --- | --- |
| Listings | `e5c48423cee36f037b03dcd26e9163f8e2942539` · `everbell-list-bgnwk` | `sha256:c307a5bee1e6b6c5c890e6146a6126f44edbae6375f64b71eca3e59385ca1aad` |
| Exchanges and browser | `d6533dc097c442e658a8b4e26f9aec17215559fb` · `everbell-swap-974mh` | `sha256:9a113c763e7225873a4f177d65d4445ea9261ed9b878ea420010517198d820fb` |

The package suites passed 15 and 23 tests respectively, with one opt-in skip.
Independent checks covered 119 HTTP status, media and schema assertions,
including two ten-client races with one winner each. Format checks were off.
A first browser probe timed out assuming the browse view was open. Explicit
navigation passed owner self-rejection, cancellation, re-reservation, both
stale requests returning 409, handoff and reload. No application edit was needed.

## Scope of the evidence

The [separate provider qualification](https://github.com/davgordo/backstage-gitea/blob/bf643716fe7e905e87ef54b37b8c7e661ff33e61/rhdh-packaging/catalog/delivery.md)
exercised native GitHub and adapted Gitea provisioning, delivery and promotion
with operator-reviewed fixtures. Packaged startup checks verify provider
selection. An autonomous GitHub mission, fresh cluster installation and
delivery using the newer release pins remain unverified. In-flight mission
state remains process-local. Reconcile external effects before recovery.
