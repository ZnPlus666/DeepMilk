import { build } from 'esbuild'
import { createHash } from 'node:crypto'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
// Resolve paths from this script, including when invoked outside renderer/.
process.chdir(path.dirname(fileURLToPath(import.meta.url)))
import { writeFile, mkdir, readdir, copyFile, unlink, readFile } from 'node:fs/promises'
const out = path.resolve('../app/src/main/assets/chat-renderer')
await mkdir(out, {recursive: true})
const adapters = {
  '/i18n/index.js': 'adapters/i18n.ts',
  '/app/theme.js': 'adapters/theme.ts',
  '/utils/clipboard.js': 'adapters/clipboard.ts',
  '/components/base/toastState.js': 'adapters/toast.ts',
  '/components/messages/scrollContext.js': 'adapters/scroll.ts'
}
const result = await build({
  absWorkingDir: process.cwd(),
  entryPoints: ['index.tsx'], outdir: out, entryNames: 'renderer',
  bundle: true, splitting: true, format: 'esm', minify: true, legalComments: 'linked',
  jsx: 'automatic', target: ['chrome87'], metafile: true,
  loader: {'.woff': 'file', '.woff2': 'file', '.ttf': 'file'},
  define: {'process.env.NODE_ENV': '"production"'},
  plugins: [{name: 'android-host', setup(api) {
    api.onResolve({filter: /\.js$/}, args => {
      const resolved = path.resolve(args.resolveDir, args.path).replaceAll('\\', '/')
      for (const [suffix, file] of Object.entries(adapters)) {
        if (resolved.endsWith(suffix)) return {path: path.resolve(file)}
      }
    })
  }}]
})
const outputs = new Set(Object.keys(result.metafile.outputs).map(file => path.resolve(file)))
for (const output of Object.values(result.metafile.outputs)) {
  for (const dependency of output.imports) {
    if (!dependency.external && !outputs.has(path.resolve(dependency.path))) {
      throw new Error('Missing bundled asset ' + dependency.path)
    }
  }
}
for (const file of await readdir(out, {withFileTypes: true})) {
  const generated = path.join(out, file.name)
  if (file.isFile() && file.name !== 'index.html' && !outputs.has(generated)) {
    await unlink(generated)
  }
}
const packages = new Set(Object.keys(result.metafile.inputs).flatMap(file => {
  const match = file.match(/(?:^|\/)node_modules\/((?:@[^/]+\/)?[^/]+)/)
  return match ? [match[1]] : []
}))
const licenses = path.resolve('../app/src/main/assets/licenses/chat-renderer')
await mkdir(licenses, {recursive: true})
for (const name of packages) {
  const directory = path.resolve('node_modules', name)
  for (const file of await readdir(directory)) {
    if (/^(license|copying)(\.|$)/i.test(file)) {
      await copyFile(path.join(directory, file), path.join(licenses, name.replace('/', '-') + '-' + file))
    }
  }
}
await writeFile(path.join(out, 'index.html'), `<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self'; img-src 'self' data:; connect-src 'none'"><link rel="stylesheet" href="renderer.css"></head><body class="light"><div id="root"></div><script type="module" src="renderer.js"></script></body></html>`)
const cacheVersion = createHash('sha256')
for (const file of [...outputs, path.join(out, 'index.html')].sort()) {
  cacheVersion.update(path.basename(file)).update('\0').update(await readFile(file)).update('\0')
}
await writeFile(path.join(out, 'render-cache-version'), cacheVersion.digest('hex'))
console.log(`Bundled ${Object.keys(result.metafile.outputs).length} renderer assets`)

// Build metadata stays outside packaged assets and supports dependency/reachability audits.
await mkdir('build', {recursive: true})
await writeFile('build/metafile.json', JSON.stringify(result.metafile, null, 2))
