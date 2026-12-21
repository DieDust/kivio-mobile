import test from 'node:test'
import assert from 'node:assert/strict'
import {
  detectAgentBrand,
  detectModelBrand,
  groupModelsByProvider,
  isOpaqueProviderId,
  modelTags,
} from './modelMeta'

const zh = (z: string) => z

test('detectAgentBrand maps builtin, chat, and external CLIs to distinct brands', () => {
  assert.equal(detectAgentBrand('builtin', 'Kivio Agent'), 'kivio-agent')
  assert.equal(detectAgentBrand('chat', 'Kivio Chat'), 'kivio-chat')
  assert.equal(detectAgentBrand('antigravity', 'Antigravity'), 'antigravity')
  assert.equal(detectAgentBrand('claude', 'Claude Code'), 'claude')
  assert.equal(detectAgentBrand('codex', 'Codex'), 'codex')
  assert.equal(detectAgentBrand('gemini', 'Gemini CLI'), 'gemini')
  assert.equal(detectAgentBrand('opencode', 'OpenCode'), 'opencode')
  assert.equal(detectAgentBrand('kimi', 'Kimi CLI'), 'kimi')
  assert.equal(detectAgentBrand('custom-cli', 'My Agent'), 'generic')
})

test('detectModelBrand and modelTags classify popular model families and badges', () => {
  assert.equal(detectModelBrand('deepseek-v4.1-flash'), 'deepseek')
  assert.equal(detectModelBrand('hy4-flash-free'), 'hunyuan')
  assert.equal(detectModelBrand('glm-5.4'), 'zhipu')
  assert.equal(detectModelBrand('gpt-6.1-sol'), 'openai')
  assert.equal(detectModelBrand('qwen3.8-flash-next'), 'qwen')
  assert.equal(detectModelBrand('sonnet[1m]'), 'claude')
  assert.equal(detectModelBrand('gemini-2.5-pro'), 'gemini')
  assert.equal(detectModelBrand('MiniMax-M1'), 'minimax')

  assert.deepEqual(
    modelTags('hy4-flash-free', zh).map((t) => t.label),
    ['免费', '高速'],
  )
  assert.deepEqual(
    modelTags('deepseek-reasoner', zh).map((t) => t.label),
    ['推理'],
  )
})

test('groupModelsByProvider groups opaque timestamp provider IDs into clean channel labels', () => {
  assert.equal(isOpaqueProviderId('provider-1794821694667'), true)
  assert.equal(isOpaqueProviderId('openai'), false)

  const groups = groupModelsByProvider(
    [
      { id: 'deepseek-v4.1-flash', name: 'deepseek-v4.1-flash', providerId: 'provider-1794821694667' },
      { id: 'hy4-flash-free', name: 'hy4-flash-free', providerId: 'provider-1794821694667' },
      { id: 'glm-5.4', name: 'glm-5.4', providerId: 'provider-1795706822234' },
      { id: 'glm-5.3-flash', name: 'glm-5.3-flash', providerId: 'provider-1795706822234' },
      { id: 'claude-sonnet-4-6', name: 'claude-sonnet-4-6', providerId: 'anthropic', providerName: 'Anthropic 直连' },
    ],
    zh,
  )

  assert.equal(groups.length, 3)
  assert.equal(groups[0]?.label, '自定义通道 1')
  assert.equal(groups[0]?.models.length, 2)
  assert.equal(groups[1]?.label, '智谱 GLM · 通道 2')
  assert.equal(groups[1]?.brand, 'zhipu')
  assert.equal(groups[1]?.models.length, 2)
  assert.equal(groups[2]?.label, 'Anthropic 直连')
})
