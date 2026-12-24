import { corners } from './corners'
import { MotionPress as Pressable } from './phoneMotion'
import React, { useState, useEffect, useRef, useLayoutEffect } from 'react'
import { View, Text, ScrollView, Share, StyleSheet, Platform } from 'react-native'
import {
  BarChart3,
  Clock,
  Globe,
  FolderOpen,
  ScanText,
  FileText,
  Sparkles,
  Check,
  Plus,
  Columns2,
  ChevronRight,
  Share2,
  Trash2,
  Smartphone,
  Bug,
  Monitor,
  ListChecks,
  TimerReset,
  PenLine,
  Copy,
  type LucideIcon,
} from 'lucide-react-native'
import { ReturnList, useDiscardChanges } from './phoneForms'
import { SkillIssue } from './skillLabels'
import { Segments, Toggle, Button, Field, useKit } from './kit'
import { RevealMotion, animateLayout } from './gestures'
import { usePrompt } from './prompts'
import { recipeMatches } from './skillRecipes'
import {
  applyReview,
  inspectSkills,
  type ReviewMode,
  type ReviewHandler,
  type CheckedReview,
} from './skillReview'
import type { PhoneSkill, SkillBook } from '../../modules/kivio-agent'
import {
  builtinSkills,
  blankSkill,
  skillDraft,
  skillMarkdown,
  updateSkill,
  toggleSkill,
  dropSkill,
} from './phoneSkills'

const glyphs: Record<string, LucideIcon> = {
  research: Globe,
  numbers: BarChart3,
  compare: Columns2,
  agenda: Clock,
  document: FileText,
  files: FolderOpen,
  screen: ScanText,
  debug: Bug,
  phone: Smartphone,
  desktop: Monitor,
  checklist: ListChecks,
}
const row = { flexDirection: 'row', alignItems: 'center' } as const
type Page = 'browse' | 'memory' | 'detail' | 'edit' | 'preview' | 'review' | 'saved'
type Props = {
  book: SkillBook
  save: (next: SkillBook, operation?: 'merge' | 'undo') => Promise<boolean>
  active?: string
  choose: (s?: PhoneSkill) => void
  initial?: PhoneSkill
  back: React.RefObject<(() => boolean) | null>
  context: string
  review?: ReviewHandler
  online?: boolean
}

export function SkillLibrary({ book, save, active, choose, initial, back, context, review, online }: Props) {
  const { c, notice, feedback, reduceMotion, t, zh } = useKit()
  const ask = usePrompt()
  const builtins = builtinSkills(zh)
  const viewport = useRef<React.ComponentRef<typeof ScrollView>>(null)
  const [page, set] = useState<Page>(
    initial
      ? book.custom.some((s) => s.id === initial.id)
        ? 'detail'
        : initial.from
          ? 'preview'
          : 'edit'
      : 'browse',
  )
  const [draft, edit] = useState<PhoneSkill>(initial || blankSkill)
  const [base, revision] = useState(book.revision)
  const discard = useDiscardChanges()
  const initialDraft = useRef(draft)
  const previousShelf = useRef<Page>('browse')
  const shelfPosition = useRef(0)
  const [pending, wait] = useState(false)
  const enabled = !book.disabled.includes(draft.id)
  const builtin = builtins.some((x) => x.id === draft.id)
  const stored = book.custom.find((x) => x.id === draft.id)
  const known = !!stored
  const unchanged =
    !!stored &&
    (['name', 'brief', 'instructions', 'starter'] as const).every(
      (k) => (draft[k] ?? '').trim() === (stored[k] ?? '').trim(),
    )
  const returnTo = useRef<Page>('browse')
  const editOrigin = useRef<PhoneSkill | undefined>(initial?.from ? initial : undefined)
  const reviewTicket = useRef(0)
  const [checking, check] = useState(false)
  const [plan, showPlan] = useState<CheckedReview>()
  const [prior, restore] = useState<SkillBook>()
  const [originals, showOriginals] = useState(false)
  const [problem, report] = useState('')
  const [saved, result] = useState<PhoneSkill>()
  const cancelCheck = () => {
    reviewTicket.current++
    check(false)
    showOriginals(false)
    showPlan(undefined)
    report('')
  }
  const select = (mode: Page, item?: PhoneSkill) => {
    cancelCheck()
    feedback('select')
    if (page === 'memory' || page === 'browse') previousShelf.current = page
    if (mode === 'edit' && page !== 'review') {
      initialDraft.current = item ?? draft
      editOrigin.current = page === 'preview' || page === 'detail' ? draft : undefined
    }
    if (item) {
      edit(item)
      revision(book.revision)
    }
    set(mode)
  }
  const leaveReview = () => {
    cancelCheck()
    set(returnTo.current)
  }
  useLayoutEffect(() => {
    back.current = () => {
      if (page === 'browse') return false
      if (pending) return true
      if (page === 'review') {
        if (originals) showOriginals(false)
        else leaveReview()
        return true
      }
      const exit = () => {
        cancelCheck()
        const original = page === 'edit' ? editOrigin.current : undefined
        if (original) edit(original)
        if (page === 'memory') viewport.current?.scrollTo({y:0,animated:false})
        set(
          original
            ? book.custom.some((x) => x.id === original.id) || builtins.some((x) => x.id === original.id)
              ? 'detail'
              : 'preview'
            : page === 'memory' || page === 'saved' ? 'browse' : previousShelf.current
        )
      }
      const dirty = page === 'edit' && (['name','brief','instructions','starter'] as const)
        .some(key => (draft[key] ?? '') !== (initialDraft.current[key] ?? ''))
      if (dirty) discard(exit)
      else exit()
      return true
    }
    return () => {
      back.current = null
    }
  })

  const write = async (next: SkillBook, then?: () => void, operation?: 'merge' | 'undo') => {
    if (pending || saving.current) return
    saving.current = true
    wait(true)
    try {
      if (await save(next, operation)) {
        feedback('confirm')
        then?.()
      }
    } catch {
      notice(t("保存失败，请重试","Couldn’t save. Try again."))
    } finally {
      saving.current = false
      wait(false)
    }
  }
  const saveResult = async (next: SkillBook, row: PhoneSkill, merged = false) => {
    await write(
      next,
      () => {
        cancelCheck()
        result(row)
        restore(merged ? book : undefined)
        edit(row)
        revision(next.revision + 1)
        set('saved')
      },
      merged ? 'merge' : undefined,
    )
  }
  const runCheck = async (mode: ReviewMode, quick = false) => {
    if (saving.current) return
    if (mode !== 'tidy' && base !== book.revision) {
      report(t("技能库已更新，请重新检查","Your skills changed. Check again."))
      return
    }
    const ticket = ++reviewTicket.current
    check(true)
    report('')
    showOriginals(false)
    try {
      const view = await inspectSkills(
        book,
        { mode, model: !quick, draft: mode === 'tidy' ? undefined : draft },
        review,
      )
      if (ticket !== reviewTicket.current) return
      if (view.action === 'clean')
        return notice(view.via === 'model' ? t("没有发现需要合并的技能","No skills to merge.") : t("本机没有发现重复项","No duplicates on this device."))
      if (view.action === 'unavailable') return notice(t("暂时无法精简，已保留原文","Couldn’t refine. Original kept."))
      if (view.action === 'save') {
        showPlan(view)
        if (!quick) await saveResult(applyReview(book, view), view.candidate!)
        return
      }
      if (
        view.action === 'merge' &&
        view.mode === 'save' &&
        known &&
        book.disabled.includes(draft.id) !== book.disabled.includes(view.target!)
      ) {
        if (!quick) await saveResult(updateSkill(book, draft), draft)
        return
      }
      returnTo.current = page === 'preview' ? 'browse' : page
      showPlan(view)
      set('review')
    } catch (e) {
      if (ticket === reviewTicket.current)
        report(e instanceof SkillIssue ? t(e.message,e.english) : t("检查失败，请重试","Check failed. Try again."))
    } finally {
      if (ticket === reviewTicket.current) check(false)
    }
  }
  const saving = useRef(false)
  useEffect(() => {
    if (page === 'preview') void runCheck('save', true)
    return () => {
      reviewTicket.current++
    }
  }, [page, draft.id])
  const commitPlan = async (separate = false) => {
    if (!plan) return
    if (page === 'preview' && !separate && online && book.custom.length && plan.action === 'save') {
      await runCheck('save')
      return
    }
    if (plan.revision !== book.revision || plan.scope !== book.scope) return report(t("技能库已更新，请重新检查","Your skills changed. Check again."))
    try {
      if (plan.action === 'refine') {
        select('edit', plan.proposal)
        return
      }
      if (plan.action === 'reuse') {
        const existing = [...book.custom, ...builtins].find((s) => s.id === plan.target)
        if (existing) select('detail', existing)
        return
      }
      if (separate && plan.candidate) await saveResult(updateSkill(book, plan.candidate), plan.candidate)
      else if (plan.action === 'merge' && plan.proposal)
        await saveResult(applyReview(book, plan), plan.proposal, true)
      else if (plan.action === 'save' && plan.candidate)
        await saveResult(applyReview(book, plan), plan.candidate)
    } catch (e) {
      report(e instanceof SkillIssue ? t(e.message,e.english) : t("保存失败，请重试","Couldn’t save. Try again."))
    }
  }
  const saveDraft = () => {
    if (!unchanged) void runCheck('save')
  }
  const toggle = (next: SkillBook) => {
    animateLayout(reduceMotion)
    void write(next)
  }
  const section = { color: c.muted, fontWeight: '500' as const, fontSize: 13, marginTop: 9, marginBottom: 3 }
  const hint = { color: c.muted, fontSize: 13, lineHeight: 20 }
  const heading = { color: c.text, fontWeight: '600' as const, fontSize: 17 }
  const tile = {
    borderRadius: corners.card,
    borderColor: c.border,
    borderWidth: StyleSheet.hairlineWidth,
    backgroundColor: c.card,
  }
  const glyph = (item: PhoneSkill) => {
    const Icon = glyphs[item.id] ?? (item.from ? TimerReset : Sparkles)
    return (
      <View
        style={{
          width: 36,
          height: 36,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: c.soft,
          borderRadius: corners.inset,
        }}
      >
        <Icon size={18} color={c.accent} />
      </View>
    )
  }
  const list = (items: PhoneSkill[]) => (
    <View style={tile}>
      {items.map((s, i) => {
        const on = !book.disabled.includes(s.id)
        const current = on && s.id === active
        return (
          <View key={s.id} style={[row, { paddingLeft: 12 }]}>
            <Pressable
              accessibilityLabel={(on ? t("使用","Use ") : t("查看","View ")) + s.name}
              accessibilityRole="button"
              onPress={() => (on ? choose(s) : select('detail', s))}
              style={({ pressed }) => [row, { flex: 1, gap: 12, opacity: pressed ? 0.5 : on ? 1 : 0.55 }]}
            >
              {glyph(s)}
              <View
                style={{
                  gap: 3,
                  flex: 1,
                  paddingVertical: 13,
                  borderTopColor: c.border,
                  borderTopWidth: i ? StyleSheet.hairlineWidth : 0,
                }}
              >
                <View style={[row, { gap: 5 }]}>
                  <Text
                    style={{ color: c.text, fontWeight: '500', fontSize: 15.5, flexShrink: 1 }}
                    numberOfLines={1}
                  >
                    {s.name}
                  </Text>
                  {current && <Check color={c.accent} size={15} />}
                </View>
                <Text style={hint} numberOfLines={2}>
                  {on
                    ? (s.name !== s.brief && s.brief) || (s.name !== s.starter && s.starter) || t("个人技能","Personal skill")
                    : t("已停用","Off")}
                </Text>
              </View>
            </Pressable>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={s.name + t("详情"," details")}
              onPress={() => select('detail', s)}
              style={({ pressed }) => ({
                width: 47,
                minHeight: 56,
                alignItems: 'center',
                justifyContent: 'center',
                opacity: pressed ? 0.5 : 1,
              })}
            >
              <ChevronRight color={c.muted} size={16} />
            </Pressable>
          </View>
        )
      })}
    </View>
  )
  const retained = [...book.custom, ...builtins].find((s) => s.id === plan?.target)
  const secondary = book.custom.find((s) => s.id === plan?.other) ?? plan?.candidate
  const previewCard = (v: PhoneSkill, label?: string, expanded = true, manage = false) => (
    <View style={[tile, { padding: 16, gap: 12 }]}>
      {!!label && <Text style={{ fontSize: 13, color: c.accent, fontWeight: '500' }}>{label}</Text>}
      <View style={[row, { gap: 12 }]}>
        {glyph(v)}
        <View style={{ flex: 1, gap: 4 }}>
          <Text style={heading}>{v.name}</Text>
          {!!v.brief && v.brief !== v.name && <Text style={hint}>{v.brief}</Text>}
        </View>
        {manage && (
          <Toggle
            disabled={pending}
            value={enabled}
            accessibilityLabel={t("启用","Enable ") + v.name}
            onValueChange={() => toggle(toggleSkill(book, v.id))}
          />
        )}
      </View>
      {expanded && (
        <View
          style={{ gap: 10, borderTopWidth: StyleSheet.hairlineWidth, borderColor: c.border, paddingTop: 12 }}
        >
          <Text selectable style={{ fontSize: 15, lineHeight: 24, color: c.text }}>
            {v.instructions}
          </Text>
          {!!v.starter && (
            <View style={{ padding: 12, borderRadius: corners.field, backgroundColor: c.soft, gap: 5 }}>
              <Text style={hint}>{t("下次可以这样说","Try saying")}</Text>
              <Text style={{ fontSize: 15, lineHeight: 22, color: c.text }}>{v.starter}</Text>
            </View>
          )}
        </View>
      )}
    </View>
  )
  const reviewPanel = () => {
    if (!plan) return null
    const tidy = plan.mode === 'tidy'
    const refine = plan.action === 'refine'
    const reuse = plan.action === 'reuse'
    const canMerge = plan.action === 'merge'
    const readOnly = plan.action === 'compare'
    const targetName = retained?.name ?? ''
    const title = refine ? t("精简预览","Refined skill") : reuse ? t("已经有这项技能","Already saved") : canMerge ? t("建议合并","Merge suggestion") : t("请对比两份技能","Compare skills")
    const canKeep =
      !tidy &&
      !reuse &&
      !refine &&
      plan.candidate &&
      (!plan.candidate.from || !retained || !recipeMatches(retained, plan.candidate.from))
    return (
      <>
        <Text style={heading}>{title}</Text>
        {canMerge && (
          <Text style={hint}>
            {secondary?.name === targetName
              ? t("保留已有技能，补充本次新增的步骤。","Keep the existing skill and add the new steps.")
              : t(`「${secondary?.name}」可并入「${targetName}」。保留原名称和启用状态。`, `Merge “${secondary?.name}” into “${targetName}”. This keeps the name and current on/off setting.`)}
          </Text>
        )}
        {readOnly && <Text style={hint}>{t("步骤顺序或长度不适合直接合并，已保留原文。","The steps differ in order or length. Originals kept.")}</Text>}
        {reuse &&
          retained &&
          previewCard(retained, book.disabled.includes(retained.id) ? t("已有技能 · 已停用","Existing skill · Off") : undefined)}
        {plan.proposal && previewCard(plan.proposal, canMerge ? t("合并后","After merge") : undefined)}
        {!reuse && !readOnly && (
          <Pressable
            accessibilityRole="button"
            accessibilityState={{ expanded: originals }}
            onPress={() => {
              animateLayout(reduceMotion)
              showOriginals(!originals)
            }}
            style={[row, { minHeight: 42, gap: 5 }]}
          >
            <Text style={{ fontSize: 15, color: c.accent }}>
              {originals ? t("收起原文","Hide original") : refine ? t("查看原文","Show original") : t("对比两份原文","Compare originals")}
            </Text>
            <ChevronRight
              size={16}
              color={c.accent}
              style={{ transform: [{ rotate: originals ? '270deg' : '90deg' }] }}
            />
          </Pressable>
        )}
        {(originals || readOnly) && retained && previewCard(retained, t("原有技能","Existing skill"))}
        {(originals || readOnly) &&
          secondary &&
          previewCard(secondary, refine ? t("精简前","Before") : tidy ? t("另一份技能","Other skill") : t("本次内容","New content"))}
        {!readOnly && (
          <Button
            label={refine ? t("采用并编辑","Edit proposal") : reuse ? t("查看已有技能","View existing skill") : t("确认合并","Merge")}
            busy={pending}
            disabled={checking}
            onPress={() => void commitPlan()}
          />
        )}
        {canKeep && (
          <Button
            label={known ? t("仅更新当前技能","Update this skill only") : t("分开保存","Save separately")}
            variant="plain"
            disabled={pending}
            onPress={() => void commitPlan(true)}
          />
        )}
        <Button
          label={tidy ? t("保留原样","Keep both") : reuse ? t("返回","Back") : t("取消","Cancel")}
          variant="plain"
          disabled={pending}
          onPress={leaveReview}
        />
      </>
    )
  }
  return (
    <ReturnList
      position={page === 'browse' || page === 'memory' ? shelfPosition : undefined}
      ref={viewport}
      key={page === 'memory' ? 'browse' : page}
      keyboardShouldPersistTaps="handled"
      automaticallyAdjustKeyboardInsets
      keyboardDismissMode="on-drag"
      style={{ flex: 1 }}
      contentContainerStyle={{
        width: '100%',
        maxWidth: 640,
        alignSelf: 'center',
        paddingHorizontal: 17,
        paddingTop: 8,
        paddingBottom: 82,
      }}
    >
      <RevealMotion reduce={reduceMotion} offset={5} duration={175}>
        <View style={{ gap: page === 'edit' ? 16 : 11 }}>
          {!!problem && (
            <View style={[row, { gap: 9 }]}>
              <Text style={[hint, { color: c.warning, flex: 1 }]}>{problem}</Text>
              <Pressable
                accessibilityRole="button"
                onPress={() => select('browse')}
                style={{ paddingVertical: 12 }}
              >
                <Text style={{ fontSize: 14, color: c.accent }}>{t("返回技能库","Back to skills")}</Text>
              </Pressable>
            </View>
          )}
          {page === 'preview' && (
            <>
              <Text style={heading}>{t("存为技能","Save skill")}</Text>
              {previewCard(draft)}
              <Button
                label={checking ? t("检查已有技能…","Checking skills…") : t("保存技能","Save skill")}
                busy={pending || checking}
                disabled={!plan || !!problem}
                onPress={() => void commitPlan()}
              />
              <Button
                icon={PenLine}
                label={t("编辑内容","Edit")}
                variant="plain"
                disabled={pending}
                onPress={() => select('edit', draft)}
              />
            </>
          )}
          {page === 'review' && reviewPanel()}
          {page === 'saved' && saved && (
            <>
              <View style={[row, { gap: 8, paddingTop: 5 }]}>
                <Check size={20} color={c.success} />
                <Text style={heading}>{prior ? t("已合并","Merged") : t("已保存","Saved")}</Text>
                {prior && prior.revision + 1 === book.revision && (
                  <Pressable
                    accessibilityRole="button"
                    style={{ marginLeft: 'auto', padding: 10 }}
                    disabled={pending}
                    onPress={() =>
                      void write(
                        { ...prior, revision: book.revision },
                        () => {
                          restore(undefined)
                          notice(t("已撤销合并","Merge undone"))
                          select('browse')
                        },
                        'undo',
                      )
                    }
                  >
                    <Text style={{ color: c.accent, fontSize: 15 }}>{t("撤销合并","Undo merge")}</Text>
                  </Pressable>
                )}
              </View>
              {previewCard(saved)}
              {!book.disabled.includes(saved.id) && (
                <Button label={t("在对话中使用","Use in chat")} onPress={() => choose(saved)} />
              )}
              <Button label={t("返回技能库","Back to skills")} variant="plain" onPress={() => select('browse')} />
            </>
          )}
          {(page === 'browse' || page === 'memory') && (
            <View style={[row, { gap: 10, marginBottom: 6 }]}>
              <View style={{flex:1}}>
                <Segments variant="pill" noMargin
                  items={[t('技能库','Skills'), t('我的习惯','Habits')]}
                  index={page === 'memory' ? 1 : 0}
                  onChange={index=>{
                    cancelCheck()
                    viewport.current?.scrollTo({y:0,animated:false})
                    set(index === 1 ? 'memory' : 'browse')
                  }}/>
              </View>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={t("新建技能","New skill")}
                onPress={() => select('edit', blankSkill())}
                style={({ pressed }) => ({
                  width: 44,
                  height: 44,
                  backgroundColor: c.soft,
                  borderRadius: corners.pill,
                  alignItems: 'center',
                  justifyContent: 'center',
                  opacity: pressed ? 0.65 : 1,
                })}
              >
                <Plus color={c.accent} size={21} />
              </Pressable>
            </View>
          )}
          {page === 'browse' && (
            <RevealMotion reduce={reduceMotion} offset={4} duration={155}><View style={{gap:11}}>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={t("自动选择技能","Auto-select skill")}
                onPress={() => choose()}
                style={({ pressed }) => [
                  row,
                  { gap: 10, paddingVertical: 7, paddingHorizontal: 9, opacity: pressed ? 0.55 : 1 },
                ]}
              >
                <Sparkles color={c.accent} size={19} />
                <Text style={{ ...heading, flex: 1, fontSize: 16 }}>{t("自动选择","Auto-select")}</Text>
                {!active && <Check size={18} color={c.accent} />}
              </Pressable>
              {!!book.custom.length && (
                <>
                  <View style={[row, { gap: 12 }]}>
                    <Text numberOfLines={1} style={[section, { flex: 1 }]}>
                      {t("我的技能 ·","My skills ·")} {context}
                    </Text>
                    {book.custom.length > 1 && (
                      <Pressable
                        accessibilityRole="button"
                        accessibilityLabel={t("整理已有技能","Review skills")}
                        onPress={() => void runCheck('tidy')}
                        disabled={checking || pending}
                        style={[row, { minHeight: 44, gap: 5 }]}
                      >
                        <Sparkles size={16} color={c.accent} />
                        <Text style={{ fontSize: 14, color: c.accent }}>{checking ? t("正在检查…","Checking…") : t("整理","Organize")}</Text>
                      </Pressable>
                    )}
                  </View>
                  {list(book.custom)}
                </>
              )}
              <Text style={section}>{t("内置技能","Built-in skills")}</Text>
              {list(builtins)}
            </View></RevealMotion>
          )}
          {page === 'edit' && (
            <>
              <View style={[row, { gap: 12 }]}>
                <Text style={[heading, { flex: 1 }]}>{known ? t("编辑技能","Edit skill") : t("新建技能","New skill")}</Text>
                {online && (
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={t("让模型精简当前技能","Refine with the model")}
                    disabled={pending || checking || !draft.name.trim() || !draft.instructions.trim()}
                    onPress={() => void runCheck('refine')}
                    style={[
                      row,
                      {
                        gap: 6,
                        minHeight: 44,
                        opacity: draft.instructions.trim() && draft.name.trim() ? 1 : 0.5,
                      },
                    ]}
                  >
                    <Sparkles size={16} color={c.accent} />
                    <Text style={{ fontSize: 14, color: c.accent }}>{checking ? t("检查中…","Checking…") : t("智能精简","Refine")}</Text>
                  </Pressable>
                )}
              </View>
              {(
                [
                  ['name', t("名称","Name"), t("例如，每周项目简报","e.g. Weekly report"), 36],
                  ['brief', t("适用场景","When to use"), t("什么时候自动使用","When should this run?"), 92],
                  ['instructions', t("步骤与输出","Steps and output"), t("写下要核对的步骤和希望的结果格式","Describe the checks and result format"), 1200],
                  ['starter', t("示例指令","Example prompt"), t("选择时可填入输入框，发送前可修改","You can edit this before sending"), 240],
                ] as const
              ).map(([k, label, ph, limit]) => (
                <Field
                  key={k}
                  label={label}
                  value={draft[k]}
                  maxLength={limit}
                  placeholder={ph}
                  multiline={k !== 'name'}
                  onChangeText={(v) => {
                    cancelCheck()
                    edit({ ...draft, [k]: v })
                  }}
                  style={
                    k === 'instructions'
                      ? { minHeight: 135, maxHeight: 248, textAlignVertical: 'top' }
                      : undefined
                  }
                />
              ))}
              <Text style={hint}>
                {context} · {online ? t("查重只看名称和场景。智能精简会将当前技能交给模型。","Duplicates are checked by name and use case. Refining sends the current skill to the model.") : t("本机查重","Checked on device")}
              </Text>
              <Button
                label={t("保存技能","Save skill")}
                busy={pending || checking}
                disabled={unchanged || !draft.name.trim() || !draft.instructions.trim()}
                onPress={() => void saveDraft()}
              />
            </>
          )}
          {page === 'detail' && (
            <>
              {previewCard(draft, undefined, true, true)}
              {enabled && <Button label={t("在对话中使用","Use in chat")} onPress={() => choose(draft)} />}
              <Button
                label={builtin ? t("复制并编辑","Duplicate and edit") : t("编辑技能","Edit skill")}
                icon={builtin ? Copy : PenLine}
                variant="secondary"
                onPress={() => select('edit', builtin ? { ...draft, id: blankSkill().id } : draft)}
              />
              <Button
                label={t("分享 SKILL.md 文本","Share SKILL.md")}
                icon={Share2}
                variant="plain"
                onPress={() => {
                  void Share.share({ message: skillMarkdown(draft,zh), title: draft.name }).catch(() =>
                    notice(t("暂时无法分享","Can’t share right now.")),
                  )
                }}
              />
              {!builtin && (
                <Button
                  label={t("删除技能","Delete skill")}
                  icon={Trash2}
                  variant="plain"
                  disabled={pending}
                  onPress={() =>
                    ask(t(`删除「${draft.name}」？`, `Delete “${draft.name}”?`), t("删除后不会再用于新对话。","Deleted skills won’t be used in new chats."), [
                      { text: t("取消","Cancel"), style: 'cancel' },
                      {
                        text: t("删除","Delete"),
                        style: 'destructive',
                        onPress: () => void write(dropSkill(book, draft.id), () => set('browse')),
                      },
                    ])
                  }
                />
              )}
            </>
          )}
          {page === 'memory' && (
            <RevealMotion reduce={reduceMotion} offset={4} duration={155}><View style={{gap:11}}>
              <Text style={section}>{context}</Text>
              <View style={[tile, { padding: 15, gap: 16 }]}>
                <View style={[row, { gap: 13 }]}>
                  <Text style={{ ...heading, flex: 1, fontSize: 15.5 }}>{t("记住常用步骤","Remember common steps")}</Text>
                  <Toggle
                    accessibilityLabel={t("记住常用步骤","Remember common steps")}
                    disabled={pending}
                    value={book.remember}
                    onValueChange={(v) => toggle({ ...book, remember: v, auto: v && book.auto })}
                  />
                </View>
                <Text style={hint}>{Platform.OS === 'android'
                  ? t("本机最多保留 12 组步骤和次数。路径记 14 天，离线状态查询的匹配标记记 7 天。每次重新读数，不保存原文、截图或参数。","Keep up to 12 recent procedures and counts on this device. Routes last 14 days, offline lookup tags 7 days. Readings are always live. No chat text, screenshots or arguments.")
                  : t("本机最多保留 12 组已完成的步骤和次数，不保存对话原文、截图或参数。","Keep up to 12 recent procedures and counts on this device. No chat text, screenshots or arguments.")}</Text>
                {book.remember && (
                  <>
                    <View
                      style={[
                        row,
                        {
                          gap: 13,
                          paddingTop: 14,
                          borderTopWidth: StyleSheet.hairlineWidth,
                          borderColor: c.border,
                        },
                      ]}
                    >
                      <Text style={{ ...heading, flex: 1, fontSize: 15.5 }}>{t("自动生成技能","Create skills automatically")}</Text>
                      <Toggle
                        accessibilityLabel={t("自动生成技能","Create skills automatically")}
                        value={book.auto}
                        disabled={pending}
                        onValueChange={(v) => toggle({ ...book, auto: v })}
                      />
                    </View>
                    <Text style={hint}>{t("多步流程成功两次后查重，合适的才生成技能。单步只记经验，相似流程由你决定是否合并。","After two successful runs, eligible workflows become skills. Single steps stay in recent history. You decide whether to merge similar skills.")}</Text>
                    {Platform.OS === 'android' && <Text style={hint}>{online
                      ? t("轻量模型只核对标准步骤名和成功次数。离线时在本机整理。","The lightweight model checks only standard step names and successful runs. Offline review stays on device.")
                      : t("本次在手机上整理步骤。","These steps are organized on this device.")}</Text>}
                  </>
                )}
              </View>
              {!!book.patterns.length && (
                <>
                  <Text style={section}>{t("近期步骤","Recent steps")}</Text>
                  <View style={tile}>
                    {book.patterns.map((item) => {
                      const saved = book.custom.find((s) => recipeMatches(s, item.key))
                      return (
                        <Pressable
                          key={item.key}
                          accessibilityRole="button"
                          onPress={() =>
                            saved
                              ? select('detail', saved)
                              : select('preview', skillDraft(item.key.split('|')) ?? blankSkill())
                          }
                          style={({ pressed }) => [
                            row,
                            { minHeight: 56, padding: 13, gap: 9, opacity: pressed ? 0.6 : 1 },
                          ]}
                        >
                          <Text style={{ flex: 1, fontSize: 15, color: c.text }}>{item.name}</Text>
                          <Text style={hint}>{t(`${item.count} 次`, `×${item.count}`)}</Text>
                          <Text style={{ color: c.accent, fontSize: 13 }}>
                            {saved ? t("查看","View") : item.review ? t("对比","Compare") : t("创建","Create")}
                          </Text>
                        </Pressable>
                      )
                    })}
                  </View>
                  <Button
                    label={t("清空习惯记录","Clear habit history")}
                    variant="plain"
                    disabled={pending}
                    onPress={() =>
                      ask(t("清空当前范围的记录？","Clear this history?"), t("已生成的技能会保留，可在技能库删除。","Generated skills stay in your library."), [
                        { text: t("取消","Cancel"), style: 'cancel' },
                        {
                          text: t("清空","Clear"),
                          style: 'destructive',
                          onPress: () => void write({ ...book, patterns: [] }),
                        },
                      ])
                    }
                  />
                </>
              )}
            </View></RevealMotion>
          )}
        </View>
      </RevealMotion>
    </ReturnList>
  )
}
