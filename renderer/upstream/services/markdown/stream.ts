import type { Nodes, Root } from 'mdast'
import { toMdAst } from './parse.js'

type Options = Parameters<typeof toMdAst>[1]
type Boundary = { count: number; offset: number; lines: number }

// A blank line after a top-level paragraph/heading ends its block. Never
// cut inside a list, table, quote, fence or formula. A later definition
// can still change a link anywhere before it, so keep '[' in the live tail.
function boundary(text: string, ast: Root): Boundary | undefined {
  const bracket = text.indexOf('[')
  for (let i = ast.children.length - 1; i >= 0; i--) {
    const node = ast.children[i]
    const end = node.position?.end
    if (!end || end.offset == null || (node.type !== 'paragraph' && node.type !== 'heading')) continue
    if (bracket >= 0 && bracket < end.offset) continue
    if (text.startsWith('\n\n', end.offset)) {
      return { count: i + 1, offset: end.offset + 2, lines: end.line + 1 }
    }
  }
}

// Preserve document-relative positions, in particular code/diagram keys.
function relocate(node: Nodes, cut: Boundary) {
  if (node.position) {
    for (const p of [node.position.start, node.position.end]) {
      p.line += cut.lines
      if (p.offset != null) p.offset += cut.offset
    }
  }
  if ('children' in node) node.children.forEach(child => relocate(child, cut))
}

// Single chat lines with no Markdown delimiters, trimming or autolinks.
// Use separate positions because the live tail is relocated in place.
function parse(text: string, options: Options): Root {
  if (!text || text.startsWith(' ') || text.endsWith(' ') || /[^a-zA-Z0-9 ,!?'";:\u0080-\uFEFE\uFF00-\uFFFF]/.test(text)) {
    return toMdAst(text, options)
  }
  const position = () => ({
    start: {line: 1, column: 1, offset: 0},
    end: {line: 1, column: text.length + 1, offset: text.length},
  })
  return {type: 'root', position: position(), children: [{
    type: 'paragraph', position: position(), children: [{type: 'text', value: text, position: position()}],
  }]}
}

function append(text: string, options: Options, ast: Root, cut: Boundary): Root {
  const tail = parse(text.slice(cut.offset), options)
  relocate(tail, cut)
  if (tail.position && ast.position) tail.position.start = ast.position.start
  tail.children = ast.children.slice(0, cut.count).concat(tail.children)
  return tail
}

// One short-lived cache per reply. Only the new tail is mutated.
export function createStreamParser() {
  let previous: { text: string; ast: Root; options: Options; cut?: Boundary } | undefined
  return (text: string, options: Options): Root => {
    const last = previous
    const same = last && options.disableLink === last.options.disableLink &&
      (options.sources === last.options.sources ||
        (options.sources?.length === 0 && last.options.sources?.length === 0))
    if (same && text === last.text) return last.ast
    let ast: Root
    try {
      ast = same && last.cut && text.startsWith(last.text) && text[last.cut.offset] !== '\uFEFF'
        ? append(text, options, last.ast, last.cut)
        : parse(text, options)
    } catch {
      // An unfinished math flow can throw when the next block interrupts it.
      // Retry all syntax on the next update, never freeze a recovery result.
      previous = undefined
      try {
        return toMdAst(text, options, false)
      } catch {
        return {type: 'root', children: [{type: 'paragraph', children: [{type: 'text', value: text}]}]}
      }
    }
    previous = { text, ast, options, cut: boundary(text, ast) }
    return ast
  }
}
