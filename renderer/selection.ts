import {formulaSelector} from './selectors'

function formulaAt(node: Node | null): Element | null {
  return (node instanceof Element ? node : node?.parentElement)?.closest(formulaSelector) ?? null
}

function selectionText(range: Range): string {
  const contents = range.cloneContents()
  for (const formula of contents.querySelectorAll<HTMLElement>(formulaSelector)) {
    const latex = document.createElement('span')
    latex.textContent = formula.dataset.latex ?? ''
    latex.style.whiteSpace = 'pre-wrap'
    formula.replaceWith(latex)
  }
  const text = document.createElement('div')
  text.className = 'ds-markdown'
  text.setAttribute('aria-hidden', 'true')
  text.style.cssText = 'position:fixed;left:-100000px;top:0;width:max-content;pointer-events:none'
  text.append(contents)
  document.body.append(text)
  try { return text.innerText }
  finally { text.remove() }
}

function selectionRects(range: Range): DOMRect[] {
  const rects: DOMRect[] = []
  function addRects(boxes: Iterable<DOMRect>, node: Node) {
    const clip = (node instanceof Element ? node : node.parentElement)
      ?.closest('.markdown-table-wrapper, .ds-markdown-math, .md-code-block > pre')
      ?.getBoundingClientRect()
    for (const box of boxes) {
      const left = Math.max(0, clip?.left ?? 0, box.left)
      const right = Math.min(window.innerWidth, clip?.right ?? window.innerWidth, box.right)
      if (right <= left || box.height <= 0) continue
      const previous = rects[rects.length - 1]
      const center = box.top + box.height / 2
      if (previous && left <= previous.right + 2 && right >= previous.left - 2 &&
          Math.abs(center - (previous.top + previous.height / 2)) <= Math.min(box.height, previous.height) / 3) {
        const x = Math.min(previous.left, left), y = Math.min(previous.top, box.top)
        rects[rects.length - 1] = new DOMRect(
          x, y, Math.max(previous.right, right) - x, Math.max(previous.bottom, box.bottom) - y,
        )
      } else {
        rects.push(new DOMRect(left, box.top, right - left, box.height))
      }
    }
  }
  function visit(node: Node) {
    if (!range.intersectsNode(node)) return
    if (node instanceof Element && node.matches(formulaSelector)) {
      addRects([node.getBoundingClientRect()], node)
    } else if (node instanceof Text) {
      const selected = document.createRange()
      selected.setStart(node, range.startContainer === node ? range.startOffset : 0)
      selected.setEnd(node, range.endContainer === node ? range.endOffset : node.length)
      if (!selected.collapsed) addRects(selected.getClientRects(), node)
    } else node.childNodes.forEach(visit)
  }
  visit(formulaAt(range.commonAncestorContainer) ?? range.commonAncestorContainer)
  return rects
}

function caretAt(x: number, y: number, start: boolean): Range | null {
  const node = document.elementFromPoint(x, y)
  const caret = document.caretRangeFromPoint(x, y)
  const formula = formulaAt(node) ?? formulaAt(caret?.startContainer ?? null)
  if (!formula) return caret
  const edge = document.createRange()
  if (start) edge.setStartBefore(formula)
  else edge.setStartAfter(formula)
  edge.collapse(true)
  return edge
}

export function createTextSelection(content: HTMLElement) {
  const layer = document.createElement('div')
  layer.className = 'deepmilk-selection'
  layer.hidden = true
  const paint = document.createElement('div')
  paint.setAttribute('aria-hidden', 'true')
  let range: Range | null = null
  let allSelected = false
  let draggingStart: boolean | null = null
  let lensTop = 0, lensBottom = 0
  let rects: DOMRect[] = []
  let frame = 0

  function copy() {
    if (range) window.Android.copySelection(selectionText(range))
    clear()
  }
  function selectAll() {
    if (!range) return
    range.selectNodeContents(content)
    allSelected = true
    draw()
  }

  function handle(start: boolean) {
    const button = document.createElement('button')
    button.className = 'deepmilk-selection-handle'
    button.setAttribute('aria-label', start ? '选区起点' : '选区终点')
    let offsetX = 0, offsetY = 0
    button.onpointerdown = event => {
      if (!event.isPrimary) return
      const box = start ? rects[0] : rects[rects.length - 1]
      if (!box) return
      event.preventDefault()
      offsetX = event.clientX - (start ? box.left : box.right)
      offsetY = event.clientY - (box.top + box.height / 2)
      button.setPointerCapture(event.pointerId)
      draggingStart = start
      lensTop = box.top
      lensBottom = box.bottom
      layer.setAttribute('data-dragging', '')
      window.Android.selectionDragging(true, offsetX, lensTop, lensBottom)
    }
    button.onpointermove = event => {
      if (!range || !button.hasPointerCapture(event.pointerId)) return
      const caret = caretAt(event.clientX - offsetX, event.clientY - offsetY, start)
      if (!caret || !content.contains(caret.startContainer)) return
      const adjusted = range.cloneRange()
      if (start) adjusted.setStart(caret.startContainer, caret.startOffset)
      else adjusted.setEnd(caret.startContainer, caret.startOffset)
      if (!adjusted.collapsed && (adjusted.startContainer !== range.startContainer
          || adjusted.startOffset !== range.startOffset || adjusted.endContainer !== range.endContainer
          || adjusted.endOffset !== range.endOffset)) {
        range = adjusted
        allSelected = false
        scheduleDraw()
      }
    }
    button.onlostpointercapture = () => {
      draggingStart = null
      layer.removeAttribute('data-dragging')
      draw()
      window.Android.selectionDragging(false, 0, 0, 0)
    }
    return button
  }

  const firstHandle = handle(true), lastHandle = handle(false)
  layer.append(paint, firstHandle, lastHandle)
  document.body.append(layer)

  function draw() {
    if (!range) return
    rects = selectionRects(range)
    if (!rects.length) {
      layer.hidden = true
      window.Android.selectionGeometry('[]', allSelected)
      return
    }
    layer.hidden = false
    const inkLayer = document.createDocumentFragment()
    for (const box of rects) {
      const ink = document.createElement('span')
      ink.style.cssText = `left:${box.left}px;top:${box.top}px;width:${box.width}px;height:${box.height}px`
      inkLayer.append(ink)
    }
    paint.replaceChildren(inkLayer)
    const first = rects[0], last = rects[rects.length - 1]
    function position(button: HTMLElement, box: DOMRect, x: number, start: boolean) {
      const above = box.bottom + 18 > window.innerHeight && box.top >= 18
      const leftward = start ? x >= 16 : x > window.innerWidth - 16
      button.toggleAttribute('data-upward', above)
      button.toggleAttribute('data-leftward', leftward)
      const y = above ? box.top - 30 : Math.min(box.bottom, window.innerHeight - 18)
      const hitLeft = x - (leftward ? 21 : 3)
      button.style.transform = `translate(${hitLeft}px,${y}px)`
      const handleTop = above ? box.top - 18 : y
      const handleLeft = leftward ? x - 16 : x
      return [hitLeft, y, hitLeft + 24, y + 30, handleLeft, handleTop,
        handleLeft + 16, handleTop + 18, x, box.top, box.bottom]
    }
    const handles = [position(firstHandle, first, first.left, true),
      position(lastHandle, last, last.right, false)]
    window.Android.selectionGeometry(JSON.stringify(handles), allSelected)
    if (draggingStart !== null) {
      const line = draggingStart ? first : last
      if (Math.abs(lensTop - line.top) >= .5 || Math.abs(lensBottom - line.bottom) >= .5) {
        lensTop = line.top
        lensBottom = line.bottom
        window.Android.selectionLensLine(lensTop, lensBottom)
      }
    }
  }

  function scheduleDraw() {
    if (frame) return
    frame = requestAnimationFrame(() => {
      frame = 0
      draw()
    })
  }

  function clear() {
    if (!range) return
    range = null
    allSelected = false
    draggingStart = null
    layer.hidden = true
    layer.removeAttribute('data-dragging')
    paint.replaceChildren()
    window.Android.selectionClosed()
  }

  function selectAt(x: number, y: number): boolean {
    const formula = formulaAt(document.elementFromPoint(x, y))
    const selection = document.createRange()
    if (formula && content.contains(formula)) selection.selectNode(formula)
    else {
      const caret = document.caretRangeFromPoint(x, y)
      const text = caret?.startContainer
      if (!caret || !(text instanceof Text) || !content.contains(text) || !text.length) return false
      const wholeFormula = formulaAt(text)
      if (wholeFormula) selection.selectNode(wholeFormula)
      else {
        const index = Math.min(caret.startOffset, text.length - 1)
        const word = Array.from(text.data.matchAll(/[\p{Script=Latin}\p{N}_]+/gu))
          .find(match => index >= match.index! && index < match.index! + match[0].length)
        const start = word?.index ?? (index > 0 && /[\uDC00-\uDFFF]/.test(text.data[index]) ? index - 1 : index)
        const length = word?.[0].length ?? ((text.data.codePointAt(start) ?? 0) > 0xffff ? 2 : 1)
        selection.setStart(text, start)
        selection.setEnd(text, start + length)
      }
    }
    if (!selectionRects(selection).length) return false
    range = selection
    allSelected = false
    draw()
    return true
  }

  document.addEventListener('selectstart', event => event.preventDefault())
  document.addEventListener('click', event => {
    if (event.target instanceof Node && !layer.contains(event.target)) clear()
  }, true)
  document.addEventListener('keydown', event => { if (event.key === 'Escape') clear() })
  document.addEventListener('scroll', scheduleDraw, true)
  return {selectAt, selectAll, copy, clear, scheduleDraw}
}
