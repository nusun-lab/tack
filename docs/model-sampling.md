# Model sampling configuration

[Runtime configuration](configuration.md) · [Inference lane authoring](authoring.md#select-model-resources)

Tack resolves global model defaults and then applies any overrides supplied for the selected inference lane.

| Global environment variable | Default | Lane property suffix |
| --- | --- | --- |
| `LLM_MODEL_DEFAULT_OPENAI_TEMPERATURE` | `0` | `temperature` |
| `LLM_MODEL_DEFAULT_OPENAI_TOP_P` | `1.0` | `top-p` |
| `LLM_MODEL_DEFAULT_OPENAI_PRESENCE_PENALTY` | `0.0` | `presence-penalty` |
| `LLM_MODEL_DEFAULT_OPENAI_TOP_K` | `-1` | `top-k` |
| `LLM_MODEL_DEFAULT_OPENAI_MIN_P` | `0.0` | `min-p` |
| `LLM_MODEL_DEFAULT_OPENAI_REPETITION_PENALTY` | `1.0` | `repetition-penalty` |
| `LLM_MODEL_DEFAULT_OPENAI_REASONING_EFFORT` | unset | `reasoning-effort` |

Set `llm.inference-lane.<config-name>.<suffix>` for an override. The lane provider selects `<config-name>` with `InferenceLaneDefinition.Builder.configName(...)`. Repository-defined lane values also count as overrides. Read the [effective settings resolver](../src/main/java/us/nusun/tack/framework/inference/lane/EffectiveLaneSettings.java) for the full resolution order.

Tack passes `temperature`, `top_p`, and `presence_penalty` as OpenAI-compatible request parameters. It passes `top_k`, `min_p`, and `repetition_penalty` as custom parameters. The model server determines which custom parameters it supports. `reasoning_effort` and `chat_template_kwargs.enable_thinking` also depend on provider support.

Treat sampling as a deployment choice. Compare repeated calls on the same model, prompt, and tool surface before attributing a workflow change to sampling. Adjust context and transcript budgets through [runtime configuration](configuration.md#inference).
