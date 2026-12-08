/** Owns the existing transient scrollbar for wide code, tables, math and diagrams. */
export function createHorizontalScrollThumb(horizontalSelector: string) {
  const horizontalThumb = document.createElement('div')
  horizontalThumb.className = 'deepmilk-horizontal-thumb'
  horizontalThumb.setAttribute('aria-hidden', 'true')
  document.body.append(horizontalThumb)
  let scrollingContent: Element | null = null
  let thumbTimer: ReturnType<typeof setTimeout> | undefined
  let thumbFrame = 0
  
  function positionHorizontalThumb() {
    if (!scrollingContent?.isConnected) {
      horizontalThumb.removeAttribute('data-scrolling')
      return false
    }
    const {left, bottom, width} = scrollingContent.getBoundingClientRect()
    const range = scrollingContent.scrollWidth - scrollingContent.clientWidth
    if (range <= 1 || width <= 8) {
      horizontalThumb.removeAttribute('data-scrolling')
      return false
    }
    const track = width - 8
    const size = Math.min(track, Math.max(14, track * scrollingContent.clientWidth / scrollingContent.scrollWidth))
    const fraction = Math.max(0, Math.min(1, scrollingContent.scrollLeft / range))
    horizontalThumb.style.width = size + 'px'
    horizontalThumb.style.transform = `translate(${left + 4 + (track - size) * fraction}px, ${bottom - 6}px)`
    return true
  }
  
  document.addEventListener('scroll', event => {
    const node = event.target
    if (!(node instanceof Element) || !node.matches(horizontalSelector) || node.scrollWidth <= node.clientWidth + 1) return
    scrollingContent = node
    if (!thumbFrame) {
      thumbFrame = requestAnimationFrame(() => {
        thumbFrame = 0
        if (positionHorizontalThumb()) horizontalThumb.setAttribute('data-scrolling', '')
      })
    }
    clearTimeout(thumbTimer)
    thumbTimer = setTimeout(() => horizontalThumb.removeAttribute('data-scrolling'), 550)
  }, true)
  

  return () => { if (scrollingContent) positionHorizontalThumb() }
}
