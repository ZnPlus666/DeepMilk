import test from 'node:test'
import assert from 'node:assert/strict'
import {build} from 'esbuild'
import {fileURLToPath} from 'node:url'
import path from 'node:path'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
async function load(entry) {
  const result = await build({absWorkingDir: root, entryPoints: [entry], bundle: true, write: false, format: 'esm', platform: 'node', logLevel: 'silent'})
  return import('data:text/javascript;base64,' + Buffer.from(result.outputFiles[0].text).toString('base64'))
}
const {toMdAst} = await load('upstream/services/markdown/parse.ts')
const {readRenderCache} = await load('upstream/services/markdown/renderCache.ts')
const parse = (text, options = {}) => toMdAst(text, {sources: undefined, disableLink: false, ...options})
const nodes = ast => [ast, ...(ast.children ?? []).flatMap(nodes)]

test('headings, nested lists, tasks, tables and inline code retain their AST structure', () => {
  const ast = parse('# Title\n\n- outer\n  - inner\n- [x] done\n\n| A | B |\n| --- | --- |\n| \x60value\x60 | **bold** |')
  const all = nodes(ast)
  assert.equal(all.find(n => n.type === 'heading').depth, 1)
  assert.ok(all.filter(n => n.type === 'list').length >= 2)
  assert.equal(all.find(n => n.type === 'listItem' && n.checked === true).checked, true)
  assert.equal(all.find(n => n.type === 'table').children.length, 2)
  assert.equal(all.find(n => n.type === 'inlineCode').value, 'value')
})
test('inline/display math parse; symbols inside fenced code remain code', () => {
  const ast = parse('value $x^2$\n\n$$\nx+y\n$$\n\n~~~unknown\n  $not_math$\n~~~')
  const all = nodes(ast)
  assert.equal(all.find(n => n.type === 'inlineMath').value, 'x^2')
  assert.equal(all.find(n => n.type === 'math').value, 'x+y')
  assert.equal(all.find(n => n.type === 'code').value, '  $not_math$')
  assert.equal(all.find(n => n.type === 'code').lang, 'unknown')
})
test('unfinished streamed fences keep whitespace and do not throw', () => {
  const all = nodes(parse('~~~js\n  const x = 1;\n    next'))
  assert.equal(all.find(n => n.type === 'code').value, '  const x = 1;\n    next')
})
test('citations preserve adjacent groups; unknown indices disappear', () => {
  const sources = [{index: 1, url: 'https://example.org/one'}, {index: 2, url: 'https://example.org/two'}]
  const all = nodes(parse('text[citation:1][citation:2]。[citation:99]', {sources}))
  assert.deepEqual(all.filter(n => n.type === 'citation').map(n => n.source.index), [1, 2])
})
test('reasoning links retain their label without link interactions', () => {
  const ast = parse('[label](https://example.org)', {disableLink: true})
  assert.equal(nodes(ast).some(n => n.type === 'link'), false)
  assert.equal(nodes(ast).find(n => n.type === 'text').value, 'label')
})
test('existing literal treatment of deletion and reference syntax stays unchanged', () => {
  const ast = parse('~~text~~ [label][ref]\n\n[ref]: https://example.org')
  const text = nodes(ast).filter(n => n.type === 'text').map(n => n.value).join('')
  assert.ok(text.includes('~~text~~'))
  assert.ok(text.includes('[label][ref]'))
  assert.ok(text.includes('[ref]: https://example.org'))
})
test('invalid render caches fall back while valid caches retain math/code/diagram data', () => {
  for (const value of [undefined, '', '{', '{}', '{"ast":{}}']) assert.equal(readRenderCache(value).ast, undefined)
  const value = {ast: {type: 'root', children: []}, math: {x: {html: 'formula'}}, highlights: {js: 'code'}, diagrams: {chart: '<svg/>'}}
  assert.deepEqual(readRenderCache(JSON.stringify(value)), value)
})
