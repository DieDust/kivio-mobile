# 真实本地模型与 Kivio Agent 交付验证

2026 年 12 月 14 日，macOS arm64。使用自动化历史排序修复前的原生 Kivio Host、全新工作目录、回环地址和测试客户端。模型在同一台 Mac 的 MLX 上运行。**流式输出、重启回读和重复命令去重均通过。** 本测试覆盖宿主和客户端协议层，未使用手机界面。手机安装包不包含模型权重。

## 观测结果

在空白 Kivio Agent 对话中发送「请直接计算，2+2 等于几？仅输出一行完整等式，不要解释。」。模型实际输出包含 `2 + 2 = 4`，也输出英文解释，没有遵循格式要求。另一轮独立测试问 5+3 时模型复述了问题。可据此确认模型接入与交付路径，小模型的中文指令遵循和算术准确率仍有限。

| 指标 | 首次完整测试 | 用下方脚本复测 |
|---|---:|---:|
| 输入 / 输出 token | 3093 / 65 | 3093 / 65 |
| 首段 / 总耗时，毫秒 | 6756 / 9028 | 9349 / 12219 |
| SSE 正文片段 / WebSocket text_delta | 59 / 18 | 59 / 17 |
| 同一次运行的全部事件序号 | 1 至 22 | 1 至 21 |
| 开始 / 完成 / 工具执行 | 1 / 1 / 0 | 1 / 1 / 0 |
| 同一命令提交 / 模型调用 / 最终消息数 | 3 / 1 / 2 | 3 / 1 / 2 |

时间从本地适配器启动推理子进程计算，含冷启动、模型加载和校验。文本增量可合并，运行内的状态更新也占用序号。SSE 与 WebSocket 增量各自拼接并去除首尾空白后，与回读的助手正文一致。

首次提交后立即用相同 commandId 和 userMessageId 重发，随后正常停止宿主，保留临时数据目录重新启动，再提交一次相同命令。三次读取均为一条用户消息、一条助手消息。复测时，首次回读、重启回读及最终重放后，按顺序对每条消息的 [id, role, content] 组成的 JSON 数组求 SHA-256，三次结果均为 `2a4af774e6ad6c41f014344611f8c9c0ea0273071537206a01fa58ec4e9ed3eb`，最终 revision 为 5。新一轮的随机消息 ID 会改变摘要，只比较同次测试内的三次读取。

## 复现

使用 Node 26.0.0、uv 0.10.7、Python 3.12.12。宿主二进制 SHA-256 为 `13d7cbb64058a9b544755a6ead1fe1a3d6f570ebb8a9c345da8d4163ddbef760`。公开的 [Qwen2.5 0.5B Instruct 4bit 快照](https://huggingface.co/mlx-community/Qwen2.5-0.5B-Instruct-4bit/tree/a5339a4131f135d0fdc6a5c8b5bbed2753bbe0f3) 仅下载 278,064,920 字节的 safetensors 权重及 JSON 配置。推理使用内置 Qwen2 实现，禁用远程代码。宿主即使设定 chatTools.enabled=false 也传入了 13 个工具定义，适配器只转交纯文本，只返回 content，未执行任何工具。

在项目根目录用 Bash 运行。脚本仅在临时目录改写测试副本，使用新生成的临时授权，下载依赖和权重后关闭推理网络访问。运行结束删除测试目录。

```bash
set -eu
umask 077
lab=$(mktemp -d /tmp/kivio-mlx.XXXXXXXX)
trap 'rm -rf -- "$lab"' EXIT
cp scripts/hosts.mjs "$lab/lab.mjs"
env -i PATH="$PATH" HOME="$lab" CFFIXED_USER_HOME="$lab" TMPDIR="$lab/" UV_CACHE_DIR="$lab/uvcache" \
  XDG_CACHE_HOME="$lab/cache" HF_HUB_DISABLE_IMPLICIT_TOKEN=1 HF_HUB_DISABLE_TELEMETRY=1 \
  BIN="$PWD/artifacts/kivio-host-aarch64-apple-darwin/kivio" /bin/bash -eu <<'RUN'
cd "$HOME"
uv venv --python 3.12.12 .venv
uv pip install --only-binary :all: mlx-lm==0.28.3 mlx==0.32.5 transformers==4.57.6 safetensors==0.8.0
mkdir model
rev=a5339a4131f135d0fdc6a5c8b5bbed2753bbe0f3
for f in model.safetensors config.json tokenizer.json tokenizer_config.json special_tokens_map.json model.safetensors.index.json; do
  curl --disable -L --proto-redir '=https' --max-time 125 --retry 1 --max-filesize 279000000 -fsS \
    "https://huggingface.co/mlx-community/Qwen2.5-0.5B-Instruct-4bit/resolve/$rev/$f" -o "model/$f"
done
cat >infer.py <<'INFER'
import json,sys,hashlib
from pathlib import Path
from mlx_lm import load,stream_generate
from mlx_lm.sample_utils import make_sampler
root=Path('model')
assert hashlib.file_digest(open(root/'model.safetensors','rb'),'sha256').hexdigest()=='ddffab9cbc7bf6dde941c6724841eeca8981fcfa81ca20ff8efff1396326d153'
cfg=json.loads((root/'config.json').read_text())
assert cfg.get('model_type')=='qwen2' and not cfg.get('auto_map')
assert not json.loads((root/'tokenizer_config.json').read_text()).get('auto_map')
msgs=json.load(sys.stdin)
assert all(m['role'] in ('user','assistant','system') for m in msgs)
for m in msgs:
    if isinstance(m['content'],list):
        assert all(p['type']=='text' for p in m['content'])
        m['content']=''.join(p['text'] for p in m['content'])
model,tok=load(str(root.absolute()),tokenizer_config={'trust_remote_code':False,'local_files_only':True})
# Standard Qwen chat format, plain text only. Never interpret generated instructions or tool calls.
prompt=''.join('<|im_start|>'+m['role']+'\n'+m['content']+'<|im_end|>\n' for m in msgs)+'<|im_start|>assistant\n'
ids=tok.encode(prompt,add_special_tokens=False)
assert len(ids)<8192
for token in stream_generate(model,tok,prompt=ids,max_tokens=128,sampler=make_sampler(temp=0)):
    if token.text:print(json.dumps(token.text),flush=True)
print('inference',json.dumps(dict(prompt_tokens=token.prompt_tokens,finish=token.finish_reason,generation_tokens=token.generation_tokens,generation_tps=round(token.generation_tps,2))),file=sys.stderr)
INFER
.venv/bin/python - <<'REWRITE'
from pathlib import Path
p=Path("lab.mjs")
s=p.read_text()
def splice(start,end,body=""):
    global s
    a=s.index(start)
    s=s[:a]+body+s[s.index(end,a):]
splice("const certOptions","const b64 =")
s=s.replace("const model = 'lab-model'","const model = 'Qwen2.5-0.5B-Instruct-4bit'")
splice("      if (process.env.TRACE) console.log('fixture", "  const settings = {",r"""      console.log('provider',body.model,'stream',body.stream,'tools',body.tools?.length||0,body.messages.map(m=>m.role))
      if(!body.stream||body.model!==model||!body.messages.some(m=>m.role==='user'&&JSON.stringify(m.content).includes(prompt)))return res.writeHead(400).end()
      calls++
      const engine=spawn('.venv/bin/python',['-I','infer.py'],{env:{...clean,HF_HUB_OFFLINE:'1',TRANSFORMERS_OFFLINE:'1',HF_HUB_DISABLE_TELEMETRY:'1',TOKENIZERS_PARALLELISM:'false',ALL_PROXY:'http://127.0.0.1:1'},stdio:['pipe','pipe','inherit']})
      children.add(engine)
      const exited=once(engine,'exit')
      engine.stdin.end(JSON.stringify(body.messages))
      res.writeHead(200,{'Content-Type':'text/event-stream','Cache-Control':'no-cache'})
      const metadata={id:'chatcmpl-'+randomUUID(),model,created:Math.floor(Date.now()/1000),object:'chat.completion.chunk'}
      function event(delta,finish_reason=null){
        res.write('data: '+JSON.stringify({...metadata,choices:[{index:0,delta,finish_reason}]})+'\n\n')
      }
      event({role:'assistant'})
      const started=Date.now()
      for await(const chunk of createInterface({input:engine.stdout})){
        const content=JSON.parse(chunk); if(/[<>{}]/.test(content)){engine.kill();res.destroy();return}
        if(!frames.length)console.log('first delta ms',Date.now()-started)
        frames.push(content)
        event({content})
      }
      const [status]=await exited
      children.delete(engine)
      if(status!==0){res.destroy();return}
      console.log('SSE content frames',frames.length,'duration ms',Date.now()-started,'content',JSON.stringify(frames.join('')))
      event({},'stop')
      res.end('data: [DONE]\n\n')
    }),
  )
""")
splice("  for (let n = 0; n < (options.benchCount", "  const tmp = createServer()")
splice("  if (options.relay) {","  const { rpc, descriptor, socket, call, scopes }")
splice("  const { homeConversation }","  const create = await rpc(")
s=s.replace("检查重连后重复发送的问题","本地中文算式测试")
p.write_text(s[:s.index("  return {\n    label,")]+r"""  const id='msg_'+randomUUID(),cmd=randomUUID()
  const read=async()=> (await rpc('chat_get_conversation',{conversationId})).conversation
  assert.equal((await read()).messages.length,0)
  const events=[]
  const ws=await socket()
  ws.addEventListener('message',e=>{
     const frame=JSON.parse(e.data)
     if(JSON.stringify(frame).includes(conversationId))events.push([frame.type,frame.event,frame.payload?.type||frame.data?.type])
  })
  await once(ws,'open')
  await sleep(180)
  console.log('test',prompt)
  const response=await send(prompt,id,cmd)
  assert(response.success)
  const replay=await send(prompt,id,cmd)
  const core=x=>x.messages.map(m=>[m.id,m.role,m.content])
  assert(replay.success)
  assert.deepEqual(core(response.conversation),core(replay.conversation))
  console.log('original and replay revisions',response.conversation.revision,replay.conversation.revision)
  const first=await read()
  assert.equal(first.messages.length,2)
  assert(!first.messages.some(m=>(m.tool_calls?.length??0)>0||m.role==='tool'))
  await sleep(250)
  const protocol=events.filter(x=>x[0]==='chat_protocol').map(x=>x[1])
  const deltas=protocol.filter(x=>x.type==='text_delta')
  const counters=protocol.reduce((x,e)=>{x[e.type]=(x[e.type]??0)+1;return x},{})
  console.log('protocol counts',counters,'tool calls',first.messages.flatMap(m=>m.tool_calls||[]).length)
  assert.equal(counters.run_started,1)
  assert(deltas.length>1)
  assert(!protocol.some(e=>e.type.includes('tool')))
  assert.equal(deltas.map(x=>x.delta).join('').trim(),frames.join('').trim())
  const seq=protocol.filter(e=>e.scope==='run').map(e=>e.seq); console.log('run sequences',seq.join(',')); assert.deepEqual(seq, seq.map((_,i)=>i+1));assert.equal(counters.run_completed,1)
  assert.equal(new Set(deltas.map(x=>x.runId)).size,1)
  const digest=s=>createHash('sha256').update(JSON.stringify(core(s))).digest('hex')
  console.log('id-role-content sha256',digest(first))
  assert.equal(calls,1)
  assert.equal(first.messages.filter(m=>m.role==='user'&&m.id===id).length,1)
  assert.equal(first.messages.filter(m=>m.role==='assistant').length,1)
  assert(frames.length>=2)
  assert.equal(first.messages.find(m=>m.role==='assistant').content.trim(),frames.join('').trim())
  ws.close()
  await stop()
  await start()
  const after=await read()
  console.log('after restart sha256',digest(after))
  assert.deepEqual(core(after),core(first))
  await send(prompt,id,cmd)
  const last=await read()
  console.log('after replay sha256',digest(last))
  assert.deepEqual(core(last),core(first))
  assert.equal(calls,1)
  console.log('PASS after restart, revision',last.revision,'messages',last.messages.length,'provider calls',calls,'same command submissions 3')
  await stop()
}
const frames=[]
const prompt='请直接计算，2+2 等于几？仅输出一行完整等式，不要解释。'
try{await setup('Local');process.exit(0)}catch(e){console.error('FAILED',e.message.slice(0,200),e.stack.split('\n').filter(x=>x.includes('lab.mjs')).slice(0,2));process.exit(1)}
""")
REWRITE
node lab.mjs "$BIN"
RUN
```
