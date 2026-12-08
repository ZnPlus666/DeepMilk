import { memo, useContext, useEffect, useMemo, useRef, useState } from 'react'
import { ensureKatex, type Katex } from '../../services/markdown/katex.js'
import { RenderCacheContext, type CachedMath } from '../../services/markdown/renderCache.js'

/** renderToString 外层包裹的标签，组件自己渲染外层，这里切掉 */
const KATEX_WRAPPER = {
  inline: ['<span class="katex">', '</span>'],
  display: ['<span class="katex-display"><span class="katex">', '</span></span>'],
} as const

type MathHtmlResult = CachedMath & { pending?: boolean }

const noop = () => {}

/** KaTeX 渲染公式；出错时保留上次成功的结果（流式中公式未写完），没有则展示原文 */
const useMathHtml = (input: string, isInline: boolean): MathHtmlResult => {
  const previousResultRef = useRef<MathHtmlResult | null>(null)
  const cache = useContext(RenderCacheContext)
  const key = (isInline ? 'inline:' : 'display:') + input
  const cached = cache?.math[key]
  const loader = cached ? null : ensureKatex()
  const [loadedKatex, setKatex] = useState<Katex | null>(null)
  const katex = loader instanceof Promise ? loadedKatex : loader

  useEffect(() => {
    if (loader instanceof Promise) loader.then(setKatex, noop)
  }, [loader])

  return useMemo((): MathHtmlResult => {
    if (cached) {
      previousResultRef.current = cached.renderMode === 'katex' ? cached : null
      return cached
    }
    if (!katex) {
      return { html: input, renderMode: 'fallback', source: input, pending: true }
    }
    try {
      const [prefix, suffix] = KATEX_WRAPPER[isInline ? 'inline' : 'display']
      const html = katex
        .renderToString(input, { throwOnError: true, strict: false, displayMode: !isInline })
        .slice(prefix.length, -suffix.length)
      const result = { html, renderMode: 'katex', source: input } as const
      previousResultRef.current = result
      if (cache) cache.math[key] = result
      return result
    } catch {
      const result = previousResultRef.current ?? { html: input, renderMode: 'fallback' as const, source: input }
      if (cache) cache.math[key] = result
      return result
    }
  }, [cached, cache, key, input, isInline, katex])
}

export const MathBlock = memo(function MathBlock({ value }: { value: string }) {
  const { html, renderMode, source, pending } = useMathHtml(value, false)
  if (renderMode === 'fallback') {
    return <p className="ds-markdown-paragraph"><span data-latex={source} data-deepmilk-pending={pending ? '' : undefined}>{html}</span></p>
  }
  return (
    <span className="katex-display ds-markdown-math">
      <span className="katex" data-latex={source} dangerouslySetInnerHTML={{ __html: html }}></span>
    </span>
  )
})

export const InlineMath = memo(function InlineMath({ value }: { value: string }) {
  const { html, renderMode, source, pending } = useMathHtml(value, true)
  if (renderMode === 'fallback') {
    return <span data-latex={source} data-deepmilk-pending={pending ? '' : undefined}>{html}</span>
  }
  return <span className="katex" data-latex={source} dangerouslySetInnerHTML={{ __html: html }}></span>
})
