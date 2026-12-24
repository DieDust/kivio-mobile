//! The answering model may finish the turn immediately or request native
//! work. Neither proposal executes a command, owns a display or reads data.
use super::{
    AgentRunHandle, AgentSessionConfig, ModelCall, PolicyFuture, RunSnapshot, RuntimeMessage,
    SessionPolicy,
};
use kivio_agent_sdk::{
    agent::{
        content::AgentToolStatus,
        session::{ToolsRejected, TurnDecision},
        types::{AgentRunResult, AgentRunStatus},
    },
    model::{ModelArtifact, ModelRole},
    tools::{StaticTool, ToolFuture, ToolOutput},
};
use schemars::JsonSchema;
use serde::Deserialize;
use serde_json::{json, Value};
use std::{
    collections::BTreeMap,
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc,
    },
};

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub(super) struct Dialogue {
    system: String,
    // Only an isolated first turn may propose arguments. On a restored chat,
    // the model may request work, but cannot use old text as tool arguments.
    pub(super) context: Option<String>,
    // Set exclusively by the SDK's capability classifier. This flag must
    // never come from a prompt, a saved snapshot or the caller's JSON.
    #[serde(skip)]
    pub(super) rejected: Arc<AtomicBool>,
}

impl Dialogue {
    pub(super) fn valid(&self, input: &super::Input) -> bool {
        !input.text_only
            && !input.chat_only
            && !input.context.native_planned
            && !input.context.observations
            && input.provider.is_some()
            && input.recalled.is_empty()
            && input.context.document.is_none()
            && input.context.status.is_empty()
            && !self.system.trim().is_empty()
            && self.system.len() <= 65536
            && self.context.as_deref().is_none_or(|data| {
                input.snapshot.is_none()
                    && input.imported.is_empty()
                    && input.instructions.trim().is_empty()
                    && data.len() <= 65536
            })
    }
}

impl SessionPolicy for Dialogue {
    fn tools_rejected(&mut self, _: RunSnapshot<'_>) -> ToolsRejected {
        // Keep the one-step budget. The host can plan the current turn
        // without tools before deciding whether a plain answer is suitable.
        self.rejected.store(true, Ordering::Release);
        ToolsRejected::Plain(None)
    }

    fn prepare_request<'a>(
        &'a mut self,
        _: RunSnapshot<'a>,
        call: &'a mut ModelCall,
        _: AgentRunHandle,
    ) -> PolicyFuture<'a, Result<(), String>> {
        Box::pin(async move {
            if call.tools.is_empty() {
                return Err("No proposal tool".into());
            }
            if let Some(data) = &self.context {
                let pos = call.history.len().saturating_sub(1);
                call.history
                    .insert(pos, RuntimeMessage::text(ModelRole::User, data.clone()));
            }
            call.history.push(RuntimeMessage::system(&self.system));
            Ok(())
        })
    }

    fn finish_turn<'a>(
        &'a mut self,
        run: RunSnapshot<'a>,
        _: AgentRunHandle,
    ) -> PolicyFuture<'a, Result<TurnDecision, String>> {
        let proposed = !run.tool_records.is_empty();
        Box::pin(async move {
            // The Android host validates the complete batch against the same
            // user turn before any effect. Never synthesize a success here.
            Ok(if proposed {
                TurnDecision::Stop
            } else {
                TurnDecision::Default
            })
        })
    }
}

const TASK: &str = "propose_tasks";
const CONTINUE: &str = "request_current_task";

#[derive(Deserialize, JsonSchema)]
struct Proposal {
    steps: Vec<Step>,
    #[serde(flatten)]
    _options: BTreeMap<String, Value>,
}

#[derive(Deserialize, JsonSchema)]
struct Step {
    tool: String,
    #[serde(flatten)]
    _args: BTreeMap<String, Value>,
}

struct Propose;
impl StaticTool for Propose {
    type Args = Proposal;
    type Output = String;
    type Error = &'static str;
    type HostData = Vec<ModelArtifact>;
    fn execute<'a>(
        &'a self,
        proposal: Proposal,
    ) -> ToolFuture<'a, Result<ToolOutput<Self::HostData, String>, Self::Error>> {
        Box::pin(async move {
            if !(1..=32).contains(&proposal.steps.len())
                || proposal.steps.iter().any(|s| s.tool.trim().is_empty())
            {
                return Err("Invalid proposal");
            }
            Ok(ToolOutput::text(
                "Pending native validation. No operation performed.",
            ))
        })
    }
}

struct Ask;
impl StaticTool for Ask {
    type Args = super::tools::Empty;
    type Output = String;
    type Error = &'static str;
    type HostData = Vec<ModelArtifact>;
    fn execute<'a>(
        &'a self,
        _: Self::Args,
    ) -> ToolFuture<'a, Result<ToolOutput<Self::HostData, String>, Self::Error>> {
        Box::pin(async move { Ok(ToolOutput::text("Check the current request in isolation.")) })
    }
}

pub(super) fn register(
    config: &mut AgentSessionConfig,
    isolated: bool,
) -> Result<(), &'static str> {
    use super::tools::{definition, Allow};
    if isolated {
        config.tools.register_static(
            definition(TASK, "Propose all steps of this request together for validation. Do not report execution."),
            Propose, Arc::new(Allow(TASK)))
    } else {
        config.tools.register_static(
            definition(CONTINUE, "Request tools for this user turn only. No arguments or effects."),
            Ask, Arc::new(Allow(CONTINUE)))
    }.map_err(|_| "无法初始化任务提议")
}

// Only a single, completely emitted, validated SDK tool call can produce a
// proposal. Assistant prose, including quoted JSON, remains ordinary text.
pub(super) fn handoff(result: &AgentRunResult, isolated: bool) -> Option<Value> {
    if result.status == AgentRunStatus::Completed {
        match result.tool_records.as_slice() {
            [] if !result.content.trim().is_empty() => return None,
            [task]
                if isolated
                    && task.name == TASK
                    && task.arguments.len() <= 24576
                    && task.status == AgentToolStatus::Success
                    && task.error.is_none() =>
            {
                return Some(json!({"proposal":task.arguments}));
            }
            [task]
                if !isolated
                    && task.name == CONTINUE
                    && task.status == AgentToolStatus::Success
                    && task.error.is_none()
                    && serde_json::from_str::<super::tools::Empty>(&task.arguments).is_ok() =>
            {
                return Some(json!({"needsPlan":true,"requestedTools":true}));
            }
            _ => (),
        }
    }
    Some(json!({"needsPlan":true,"requestedTools":false}))
}
