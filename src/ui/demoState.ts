export type DemoAnswer = 'progress' | 'next'
export type DemoState = { step: 'question'; answer?: DemoAnswer } | { step: 'result'; answer: DemoAnswer }

type Action = { choose: DemoAnswer } | 'submit' | 'retry'

// This state belongs only to the open sheet. No real host, queue or draft is involved.
export function demoStep(state: DemoState, action: Action): DemoState {
  if (action === 'retry') return { step: 'question' }
  if (state.step === 'result') return state
  if (action === 'submit') return state.answer ? { step: 'result', answer: state.answer } : state
  return { step: 'question', answer: action.choose }
}
