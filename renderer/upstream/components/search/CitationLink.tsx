import type { Source } from '../../services/chat/view.js'

/** The Android host handles taps on citation markers, including groups of adjacent sources. */
export const CitationLink = ({ source }: { source: Source }) => (
  <span
    className="ds-markdown-cite"
    role="link"
    tabIndex={0}
    onKeyDown={event => {
      if (event.key === 'Enter') event.currentTarget.click()
    }}
  >
    {source.index}
  </span>
)
