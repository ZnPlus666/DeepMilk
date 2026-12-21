import { memo, useContext, useMemo } from 'react'
import type { Source } from '../../services/chat/view.js'
import { createStreamParser } from '../../services/markdown/stream.js'
import { RenderCacheContext } from '../../services/markdown/renderCache.js'
import { useScrollToBottom } from '../messages/scrollContext.js'
import { MarkdownAstRenderer } from './MarkdownAstRenderer.js'
import './markdown.css'
import './highlight.css'

/**
 * 原生宿主已经合并流式更新。正文和高度回执使用同一版本。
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
  const parse = useMemo(() => createStreamParser(), [cacheKey])
  const ast = useMemo(() => {
    if (cache?.ast) return cache.ast
    if (!content) return null
    const parsed = parse(content, { sources, disableLink })
    if (cache) cache.ast = parsed
    return parsed
  }, [cache, content, sources, disableLink, parse])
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
