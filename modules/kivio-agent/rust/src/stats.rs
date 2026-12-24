//! Phone-side timings measure what the client received, not a provider GPU benchmark.
//! Each sample covers a single successful model invocation. Local tools, UI wait,
//! cancelled attempts and wall-clock changes cannot inflate decode time.
use super::*;
use kivio_agent_sdk::{
    agent::events::RetryStatus,
    model::{StreamPart, StreamSink},
};
use std::time::Instant;

#[derive(Default)]
struct Samples {
    model_ms: u64,
    decode_ms: u64,
    decode_tokens: u64,
    first_ms: Option<u64>,
}

impl Samples {
    fn add(&mut self, elapsed: u64, output: Option<u64>, first: Option<u64>, last: Option<u64>) {
        self.model_ms = self.model_ms.saturating_add(elapsed);
        if self.first_ms.is_none() {
            self.first_ms = first;
        }
        if let (Some(tokens), Some(a), Some(b)) = (output, first, last) {
            // A collected response or coalesced frames give no meaningful decode speed.
            if tokens > 1 && tokens <= 10_000_000 && b.saturating_sub(a) >= 30 {
                self.decode_ms = self.decode_ms.saturating_add(b - a);
                self.decode_tokens = self.decode_tokens.saturating_add(tokens);
            }
        }
    }
}

#[derive(Clone, Default)]
pub(super) struct Meter(Arc<Mutex<Samples>>);

impl Meter {
    pub(super) fn wrap(&self, inner: Arc<dyn ModelRuntime>) -> Arc<dyn ModelRuntime> {
        Arc::new(Measured {
            inner,
            stats: self.clone(),
        })
    }
    pub(super) fn summary(
        &self,
        usage: Option<&kivio_agent_sdk::model::ModelUsage>,
    ) -> Option<Value> {
        let usage = usage?;
        let count = usage
            .output_tokens
            .filter(|v| *v > 0 && *v <= 100_000_000)?;
        let s = self.0.lock().ok()?;
        if s.model_ms == 0 {
            return None;
        }
        Some(json!({
            "outputTokens":count, "inputTokens":usage.input_tokens,
            "modelMs":s.model_ms, "firstMs":s.first_ms,
            "decodeMs":s.decode_ms, "decodeTokens":s.decode_tokens
        }))
    }
}

struct Measured {
    inner: Arc<dyn ModelRuntime>,
    stats: Meter,
}

struct TimedSink<'a> {
    inner: &'a mut dyn ModelOutputSink,
    start: Instant,
    first: Option<u64>,
    last: Option<u64>,
}
impl TimedSink<'_> {
    fn reset(&mut self) {
        self.first = None;
        self.last = None;
        self.start = Instant::now();
    }
}

impl StreamSink for TimedSink<'_> {
    fn emit(&mut self, part: StreamPart) -> Result<(), ModelError> {
        if matches!(&part,StreamPart::TextDelta{delta}|StreamPart::ReasoningDelta{delta}|StreamPart::ToolCallDelta{delta,..} if !delta.is_empty())
        {
            let ms = self.start.elapsed().as_millis() as u64;
            self.first.get_or_insert(ms);
            self.last = Some(ms);
        }
        self.inner.emit(part)
    }
}

impl ModelOutputSink for TimedSink<'_> {
    fn request_started(&mut self, call: &ModelCall) {
        self.reset();
        self.inner.request_started(call);
    }
    fn retry(&mut self, status: RetryStatus) {
        self.inner.retry(status)
    }
    fn reset_attempt(&mut self) {
        self.reset();
        self.inner.reset_attempt();
    }
    fn draft_snapshot(&self) -> Vec<(String, String)> {
        self.inner.draft_snapshot()
    }
}

impl ModelRuntime for Measured {
    fn generate<'a>(
        &'a self,
        call: ModelCall,
        sink: &'a mut dyn ModelOutputSink,
    ) -> ProviderFuture<'a, Result<GenerateOutput, ModelError>> {
        Box::pin(async move {
            let mut timed = TimedSink {
                inner: sink,
                start: Instant::now(),
                first: None,
                last: None,
            };
            let result = self.inner.generate(call, &mut timed).await?;
            if !result.cancelled {
                if let Ok(mut samples) = self.stats.0.lock() {
                    let tokens = result
                        .billing_usage
                        .as_ref()
                        .or(result.usage.as_ref())
                        .and_then(|u| u.output_tokens);
                    samples.add(
                        timed.start.elapsed().as_millis() as u64,
                        tokens,
                        timed.first,
                        timed.last,
                    );
                }
            }
            Ok(result)
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn measured_rounds_exclude_waiting_and_buffered_parts() {
        let mut s = Samples::default();
        s.add(1000, Some(80), Some(250), Some(850));
        s.add(900, Some(20), None, None);
        s.add(600, Some(10), Some(100), Some(100));
        s.add(650, Some(30), Some(300), Some(600));
        s.add(300, None, Some(10), Some(200));
        assert_eq!(s.first_ms, Some(250));
        assert_eq!((s.decode_ms, s.decode_tokens), (900, 110));
        assert_eq!(s.model_ms, 3450);
        assert_eq!(Meter::default().summary(None), None);
    }
}
