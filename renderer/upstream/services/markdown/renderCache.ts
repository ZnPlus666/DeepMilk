import { createContext } from 'react'
import type { Root } from 'mdast'

export type CachedMath = { html: string; renderMode: 'katex' | 'fallback'; source: string }

export type RenderCache = {
  ast?: Root
  math: Record<string, CachedMath>
  highlights: Record<string, string>
  diagrams: Record<string, string | null>
}

export const RenderCacheContext = createContext<RenderCache | null>(null)

export function readRenderCache(serialized?: string): RenderCache {
  if (serialized) {
    try {
      const data = JSON.parse(serialized)
      const isDictionary = (value: unknown) => value && typeof value === 'object' && !Array.isArray(value)
      if (data.ast?.type === 'root' && Array.isArray(data.ast.children) && isDictionary(data.math)
          && isDictionary(data.highlights) && isDictionary(data.diagrams)) return data
    } catch {
      // An incomplete or outdated entry falls back to the normal renderer.
    }
  }
  return {math: Object.create(null), highlights: Object.create(null), diagrams: Object.create(null)}
}
