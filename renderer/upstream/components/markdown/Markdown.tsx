import { memo, useContext, useMemo } from 'react'
import type { Source } from '../../services/chat/view.js'
import { toMdAst } from '../../services/markdown/parse.js'
import { RenderCacheContext } from '../../services/markdown/renderCache.js'
import { useScrollToBottom } from '../messages/scrollContext.js'
import { MarkdownAstRenderer } from './MarkdownAstRenderer.js'
import { useThrottleMarkdownRender } from './useThrottleMarkdownRender.js'
import './markdown.css'
import './highlight.css'

/**
 * 渲染链路：节流 → 解析 AST → 渲染。
 * 传入 sources 时把正文里的 [citation:N] 渲染为角标。
 */
export const Markdown = memo(function Markdown({
  content,
  loading,
  cacheKey,
  className,
  disableLink,
  sources,
}: {
  content: string
  loading: boolean
  cacheKey: string
  className?: string
  disableLink: boolean
  sources?: Source[]
}) {
  const scrollToBottom = useScrollToBottom()
  const cache = useContext(RenderCacheContext)
  const throttledMarkdown = useThrottleMarkdownRender(content, loading)
  const ast = useMemo(() => {
    if (cache?.ast) return cache.ast
    if (!throttledMarkdown) return null
    const parsed = toMdAst(throttledMarkdown, { sources, disableLink })
    if (cache) cache.ast = parsed
    return parsed
  }, [cache, throttledMarkdown, sources, disableLink])
  return ast ? (
    <MarkdownAstRenderer
      key={cacheKey}
      className={className}
      ast={ast}
      loading={loading}
      onUpdate={scrollToBottom}
    />
  ) : null
})
