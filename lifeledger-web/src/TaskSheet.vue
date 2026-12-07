<script setup lang="ts">
import { onMounted, ref, useId, watch } from 'vue'
import AppIcon from './AppIcon.vue'

defineProps<{ title: string }>()
const open = defineModel<boolean>('open', { required: true })
const emit = defineEmits<{ closed: [] }>()
const heading = useId()
const dialog = ref<HTMLDialogElement>()
const closing = ref(false)

onMounted(() => {
  watch(open, show, { immediate: true, flush: 'post' })
})

function show(value: boolean) {
  const node = dialog.value!
  if (value) {
    closing.value = false
    if (!node.open) node.showModal()
  } else if (node.open) {
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) finishClose()
    else closing.value = true
  }
}

function finishClose() {
  dialog.value!.close()
  closing.value = false
  emit('closed')
}

function finishAnimation(event: AnimationEvent) {
  if (closing.value && event.target === dialog.value && !event.pseudoElement) finishClose()
}

function dismiss(event?: MouseEvent) {
  if (event) {
    const { top, right, bottom, left } = dialog.value!.getBoundingClientRect()
    if (event.clientX >= left && event.clientX <= right && event.clientY >= top && event.clientY <= bottom) return
  }
  open.value = false
}

function wrapFocus(event: KeyboardEvent) {
  const node = dialog.value!
  const targets = Array.from(node.querySelectorAll<HTMLElement>(
    'button:not(:disabled), input:not(:disabled):not([type="hidden"]), select:not(:disabled), textarea:not(:disabled), a[href], summary, [tabindex="0"]',
  )).filter(element => element.tabIndex >= 0 && element.getClientRects().length)
  const first = targets[0]
  const last = targets.at(-1)
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault()
    last?.focus()
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault()
    first?.focus()
  }
}
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" class="task-sheet" :class="{ 'task-sheet-closing': closing }" :aria-labelledby="heading"
      @cancel.prevent="dismiss()" @click.self="dismiss" @keydown.tab="wrapFocus" @animationend="finishAnimation">
      <header class="task-sheet-header">
        <h2 :id="heading">{{ title }}</h2>
        <button type="button" class="task-sheet-close" aria-label="关闭" autofocus @click="dismiss()">
          <AppIcon name="close" />
        </button>
      </header>
      <div class="task-sheet-body"><slot /></div>
      <footer v-if="$slots.footer" class="task-sheet-footer"><slot name="footer" /></footer>
    </dialog>
  </Teleport>
</template>

<style scoped>
:global(html:has(.task-sheet[open])) { overflow: hidden; }
.task-sheet {
  position: fixed;
  inset: auto 0 0;
  width: min(100%, var(--app-width));
  max-width: none;
  max-height: calc(100dvh - max(12px, env(safe-area-inset-top)));
  margin: 0 auto;
  padding: 0;
  border: 0;
  border-radius: 24px 24px 0 0;
  color: var(--ink);
  background: var(--paper);
  box-shadow: 0 -12px 40px #171e1a19;
  overflow: hidden;
}
.task-sheet[open] {
  display: flex;
  flex-direction: column;
  animation: sheet-in 300ms var(--ease-out) both;
}
.task-sheet::backdrop { background: #141b1680; }
.task-sheet[open]::backdrop { animation: backdrop-in 300ms var(--ease-out) both; }
.task-sheet.task-sheet-closing { animation: sheet-out 235ms var(--ease-out) both; }
.task-sheet.task-sheet-closing::backdrop { animation: backdrop-out 235ms var(--ease-out) both; }
.task-sheet-header {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
  padding: 14px var(--page-gutter) 8px;
}
.task-sheet-header h2 { font-size: 1.32rem; line-height: 1.2; }
.task-sheet-close {
  display: grid;
  flex: none;
  place-items: center;
  width: 44px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: #e9eae0;
  color: var(--ink);
}
.task-sheet-close svg { width: 19px; height: 19px; }
.task-sheet-body {
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
  padding: 4px var(--page-gutter) max(18px, env(safe-area-inset-bottom));
}
.task-sheet-footer {
  flex: none;
  padding: 12px var(--page-gutter) max(18px, env(safe-area-inset-bottom));
  border-top: 1px solid var(--line);
}
@keyframes sheet-in { from { transform: translateY(100%); } to { transform: translateY(0); } }
@keyframes sheet-out { to { transform: translateY(100%); } }
@keyframes backdrop-in { from { opacity: 0; } }
@keyframes backdrop-out { to { opacity: 0; } }
@media (prefers-reduced-motion: reduce) {
  .task-sheet[open], .task-sheet[open]::backdrop { animation: none; }
}
</style>
