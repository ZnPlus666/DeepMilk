import React, {useLayoutEffect, useState} from 'react'
import {createRoot} from 'react-dom/client'
import {flushSync} from 'react-dom'
import {Markdown} from './upstream/components/markdown/Markdown'
import {createTextSelection} from './selection'
import {createHorizontalScrollThumb} from './horizontalScroll'
import {formulaSelector, horizontalSelector} from './selectors'
import {readRenderCache, RenderCacheContext, type RenderCache} from './upstream/services/markdown/renderCache'
import './upstream/app/theme.css'
import './upstream/components/messages/thinking.markdown.css'
import './host.css'
let revision = 0
let committedRevision = 0
let render: (data: any) => void
let currentCache: RenderCache | null = null
let cacheReported = false
function Content() {
  const [data, setData] = useState<any>(null)
  render = setData
  useLayoutEffect(() => {
    if (!data) return
    committedRevision = data.revision
    currentCache = data.cache
    cacheReported = data.restored
    reportHeight()
  }, [data])
  return data ? (
    <RenderCacheContext.Provider value={data.cache}>
      <Markdown content={data.text} loading={data.streaming} cacheKey={data.key} disableLink={data.reasoning} sources={data.sources} />
    </RenderCacheContext.Provider>
  ) : null
}
const root = createRoot(document.getElementById('root')!)
flushSync(() => root.render(<Content />))
const textSelection = createTextSelection(document.getElementById('root')!)
const updateHorizontalThumb = createHorizontalScrollThumb(horizontalSelector)

let heightFrame = 0
let lastHeight = -1, lastRevision = -1, lastRegions = '', lastPending = false

// Serializing a long AST must not block the frame that reveals the text.
function saveAfterPaint(cache: RenderCache, id: number) {
  setTimeout(() => {
    if (revision !== id || currentCache !== cache) return
    const snapshot = JSON.stringify(cache, function(key, value) {
      return key === 'position' && this.type !== 'code' ? undefined : value
    })
    if (snapshot.length <= 512 * 1024) window.Android.saveRenderCache(id, snapshot)
  }, 0)
}

function reportHeight() {
  if (heightFrame) return
  heightFrame = requestAnimationFrame(() => {
    heightFrame = 0
    if (committedRevision !== revision) return
    const content = document.getElementById('root')!
    const regions = Array.from(content.querySelectorAll(horizontalSelector))
      .filter(node => node.matches('.markdown-table-wrapper') || node.scrollWidth > node.clientWidth + 1)
      .map(node => {
        const {left, top, right, bottom} = node.getBoundingClientRect()
        return [left, top, right, bottom]
      })
    const pending = Array.from(content.querySelectorAll('[data-deepmilk-pending]'))
    const layoutPending = !content.firstElementChild || document.fonts.status === 'loading'
      || pending.some(node => !node.closest('[hidden]') && !node.hasAttribute('data-deepmilk-highlight'))
    const height = Math.ceil(content.getBoundingClientRect().height)
    const geometry = JSON.stringify(regions)
    if (revision !== lastRevision || height !== lastHeight || layoutPending !== lastPending || geometry !== lastRegions) {
      window.Android.height(height, revision, geometry, layoutPending)
      lastRevision = revision
      lastHeight = height
      lastRegions = geometry
      lastPending = layoutPending
    }
    if (!cacheReported && currentCache?.ast && content.firstElementChild && !pending.length) {
      cacheReported = true
      saveAfterPaint(currentCache, revision)
    }
    updateHorizontalThumb()
    textSelection.scheduleDraw()
  })
}
window.DeepMilk = {
  reportHeight,
  touchTarget,
  selectAt: textSelection.selectAt,
  copySelection: textSelection.copy,
  selectAll: textSelection.selectAll,
  clearSelection: textSelection.clear,
  render(data:any) {
    revision = data.revision
    const root = document.getElementById('root')!
    const lang = data.language === 'en' ? 'en' : 'zh'
    const theme = (data.dark ? 'dark' : 'light') + (data.milk ? ' milk' : '')
    const mode = data.reasoning ? 'ds-think-content' : ''
    if (document.documentElement.lang !== lang) document.documentElement.lang = lang
    if (document.body.className !== theme) document.body.className = theme
    document.body.toggleAttribute('data-ds-dark-theme', Boolean(data.dark))
    if (root.className !== mode) root.className = mode
    const cache = data.streaming ? null : readRenderCache(data.cachedRender)
    render({...data, cache, restored: Boolean(cache?.ast)})
  }
}

function touchTarget(x: number, y: number) {
  if (document.elementFromPoint(x, y)?.closest(formulaSelector)) {
    return [y - 9, y + 9, x, y]
  }
  const caret = document.caretRangeFromPoint(x, y)
  if (!caret || caret.startContainer.nodeType !== Node.TEXT_NODE) return null
  const length = caret.startContainer.textContent?.length ?? 0
  if (!length) return null
  const offset = Math.min(caret.startOffset, length - 1)
  caret.setStart(caret.startContainer, offset)
  caret.setEnd(caret.startContainer, offset + 1)
  const rect = caret.getBoundingClientRect()
  if (!rect.height || y < rect.top - 16 || y > rect.bottom + 16) return null
  return [rect.top, rect.bottom, (rect.left + rect.right) / 2, (rect.top + rect.bottom) / 2]
}

new ResizeObserver(reportHeight).observe(document.getElementById('root')!)
new MutationObserver(reportHeight).observe(document.getElementById('root')!, {
  childList: true, characterData: true, subtree: true,
  attributes: true, attributeFilter: ['data-deepmilk-pending', 'hidden'],
})
document.fonts.ready.then(reportHeight)
document.fonts.addEventListener('loadingdone', reportHeight)
document.fonts.addEventListener('loadingerror', reportHeight)

document.addEventListener('mousedown', event => {
  if (event.target instanceof Element && event.target.closest('a, .ds-markdown-cite')) event.preventDefault()
}, true)

document.addEventListener('click', event => {
  const el = event.target as HTMLElement
  const citation = el.closest('.ds-markdown-cite')
  if (citation) {
    event.preventDefault(); event.stopImmediatePropagation()
    const group = [citation.textContent?.trim()]
    let next = citation.nextElementSibling
    while (next?.classList.contains('ds-markdown-cite')) {group.push(next.textContent?.trim()); next = next.nextElementSibling}
    let previous = citation.previousElementSibling
    while (previous?.classList.contains('ds-markdown-cite')) {group.unshift(previous.textContent?.trim()); previous = previous.previousElementSibling}
    window.Android.citations(group.filter(Boolean).join(',')); return
  }
  const anchor = el.closest('a')
  if (anchor) {event.preventDefault(); event.stopImmediatePropagation(); window.Android.open(anchor.href)}
}, true)
window.open = ((url:string) => {window.Android.open(url); return null}) as any
window.Android.ready()
