import { useTranslate } from '../../i18n/index.js'
import { memo, useContext, useEffect, useMemo, useReducer, useState } from 'react'
import Prism from 'prismjs'
import {
  getHighlightLang,
  isHighlightLoaded,
  loadHighlight,
} from '../../services/markdown/highlight.js'
import { RenderCacheContext } from '../../services/markdown/renderCache.js'
import { IconCheckOutline16, IconCopyOutline16 } from '../base/icons.js'
import { showToast } from '../base/toastState.js'
import { copyText } from '../../utils/clipboard.js'
import { MermaidDiagram } from './MermaidDiagram.js'
import styles from './CodeBlock.module.css'

/** 代码块标题栏：左侧语言名，右侧复制 */
const CodeInfoRow = ({
  code,
  infostring,
  showDiagram,
  onToggleDiagram,
}: {
  code: string
  infostring: string
  showDiagram: boolean
  onToggleDiagram?: () => void
}) => {
  const t = useTranslate()
  const [copied, setCopied] = useState(false)
  return (
    <div className={styles.container}>
      {onToggleDiagram ? (
        <div className="md-code-block-switch" aria-label={t('mermaidSwitchLabel')}>
          <button
            type="button"
            className={styles.button}
            aria-pressed={showDiagram}
            onClick={() => !showDiagram && onToggleDiagram()}
          >
            {t('mermaidDiagram')}
          </button>
          <button
            type="button"
            className={styles.button}
            aria-pressed={!showDiagram}
            onClick={() => showDiagram && onToggleDiagram()}
          >
            {t('mermaidCode')}
          </button>
        </div>
      ) : (
        <span className={styles.name}>{infostring}</span>
      )}
      <button
        type="button"
        data-code-copy=""
        className={styles.button}
        onClick={async () => {
          if (!(await copyText(code))) {
            showToast({ key: 'copyFailed' })
            return
          }
          setCopied(true)
          setTimeout(() => setCopied(false), 1500)
        }}
      >
        {copied ? <IconCheckOutline16 /> : <IconCopyOutline16 />}
        <span>{t(copied ? 'copied' : 'copy')}</span>
      </button>
    </div>
  )
}

/** 代码块：语言包按需加载，不支持或尚未加载的语言按纯文本显示 */
export const CodeBlock = memo(function CodeBlock({
  code,
  infostring,
  offset,
  loading = false,
}: {
  code: string
  infostring: string
  offset: number | undefined
  loading?: boolean
}) {
  const isMermaid = infostring.toLowerCase() === 'mermaid'
  const [showDiagram, setShowDiagram] = useState(true)
  const cache = useContext(RenderCacheContext)
  const cacheKey = 'code:' + infostring + '\n' + code
  const cached = cache?.highlights[cacheKey]
  // 语言包注册在全局 Prism 上，每次渲染直接判断；加载完成后触发一次重渲染
  const rerender = useReducer((n: number) => n + 1, 0)[1]
  const lang = getHighlightLang(infostring)
  const loaded = lang !== null && isHighlightLoaded(lang)
  const [failedLanguage, setFailedLanguage] = useState<string | null>(null)
  const pending = cached === undefined && lang !== null && !loaded && failedLanguage !== lang
  useEffect(() => {
    if (!pending || lang === null) return
    let unmounted = false
    loadHighlight(lang).then(() => {
      if (!unmounted) rerender()
    }, () => {
      if (!unmounted) setFailedLanguage(lang)
    })
    return () => {
      unmounted = true
    }
  }, [lang, pending, rerender])
  const renderedHtml = useMemo(() => {
    if (cached !== undefined) return cached
    const name = lang !== null && loaded ? lang : 'plaintext'
    const html = Prism.highlight(code, Prism.languages[name], name)
    if (cache && !pending) cache.highlights[cacheKey] = html
    return html
  }, [cached, cache, cacheKey, code, lang, loaded, pending])
  return (
    <div className="md-code-block" data-deepmilk-highlight="" data-deepmilk-pending={pending ? '' : undefined}>
      <div className="md-code-block-banner">
        <CodeInfoRow
          code={code}
          infostring={infostring}
          showDiagram={showDiagram}
          onToggleDiagram={isMermaid ? () => setShowDiagram((show) => !show) : undefined}
        />
      </div>
      {isMermaid && (
        <div hidden={!showDiagram}>
          <MermaidDiagram code={code} loading={loading} offset={offset} />
        </div>
      )}
      {(!isMermaid || !showDiagram) && (
        <pre dangerouslySetInnerHTML={{ __html: renderedHtml }}></pre>
      )}
    </div>
  )
})
