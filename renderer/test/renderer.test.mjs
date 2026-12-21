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

const {createStreamParser} = await load('upstream/services/markdown/stream.ts')

test('each partial reply matches a fresh parse, including offsets and incomplete blocks', () => {
  for (const reply of [
    '# 开始\n\n你好🌏，**加粗**。\n\n第二段\n\n~~~js\nconst a = 1\n~~~\n\nend',
    'A\n\n- item\n\n  more\n\n- next\n\n> hello\n> world\n\nok',
    'A\n\n| x | y |\n|---|---|\n|2|3|\n\n$$\nx^2\n$$\n\n$x$',
    'A\n\n[see][id]\n\nnew\n\n[id]: https://example.org\n\n[^1]: note',
    'abc\n\n[citation:1]。\n\nB\n\n~~~mermaid\ngraph TD\nA-->B',
    'A\n\nSetext\n===\n\n   text\n\n\n\tTail\n\n\uFEFFmore',
    'A\r\n\r\nB\n\nC\n\n<x>\n\n<div>\nabc\n\ndef',
    'A\n\n$$\n\nblock\n\n$$\n\ntrailing\n\n',
  ]) {
    const incremental = createStreamParser()
    for (let i = 1; i <= reply.length; ++i) {
      const text = reply.slice(0, i)
      const options = {sources: [], disableLink: false}
      assert.deepEqual(incremental(text, options), parse(text, options), JSON.stringify(text))
    }
  }
})

test('stable paragraphs keep identity, edits, references and source changes stay fresh', () => {
  const stream = createStreamParser()
  const options = {sources: [], disableLink: false}
  const first = stream('**A**\n\nB', options)
  const next = stream('**A**\n\nBC', {...options, sources: []})
  assert.equal(first.children[0], next.children[0])
  assert.equal(next, stream('**A**\n\nBC', options))
  assert.deepEqual(first, parse('**A**\n\nB', options))
  const changed = 'New\n\n[citation:1] [here](https://example.org)'
  for (const disableLink of [false, true]) {
    for (const title of ['one','two']) {
      const flags = {disableLink, sources: [{index: 1, title}]}
      assert.deepEqual(stream(changed, flags), parse(changed, flags))
    }
  }
})

test('ordinary chat fast path preserves source ranges; syntax always gets the full parser', () => {
  const stream = createStreamParser()
  const options = {disableLink:false, sources:[]}
  for (const value of ['中文测试 😊 🎶', 'a b', '  spaces', 'x  ', 'a\tb', '😅！', '\uFEFFhi',
    '1. list', 'www.example.com', 'test@sample.com', '<a>', '&amp;', 'x\u0000y', 'x\nY',
    'hello\n\n中文 😊', 'hello\n\n中文 😊！', '# Head\n\n**new**']) {
    assert.deepEqual(stream(value, options), parse(value, options))
  }
})

test('interrupted math cannot blank a reply or poison subsequent updates', () => {
  const stream = createStreamParser()
  const options = {disableLink:false, sources:[]}
  stream('Hello.\n\n', options)
  const broken = stream('Hello.\n\n\\[ 1. first\n> quote\n~~~ \n ', options)
  assert.ok(nodes(broken).some(n => n.value?.includes('Hello.')))
  const fixed = 'Hello.\n\n$$\nx^2\n$$'
  assert.deepEqual(stream(fixed, options), parse(fixed, options))
})
