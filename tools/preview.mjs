// 只在独立的临时目录中构建预览包。正式应用既不引用测试文件，也不访问示例服务。
import { cpSync, readFileSync, writeFileSync, mkdirSync, existsSync, symlinkSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { execFileSync } from 'node:child_process'
import path from 'node:path'

const root = fileURLToPath(new URL('..', import.meta.url))
const watch = path.join(root, 'watch')
const tmp = path.join(root, '.local', 'preview')
mkdirSync(tmp, { recursive: true })
for (const item of ['src', 'package.json', 'sign/debug']) {
  cpSync(path.join(watch, item), path.join(tmp, item), { recursive: true })
}
if (!existsSync(path.join(tmp, 'node_modules'))) {
  symlinkSync(path.join(watch, 'node_modules'), path.join(tmp, 'node_modules'), 'dir')
}
const manifest = path.join(tmp, 'src/manifest.json')
const config = JSON.parse(readFileSync(manifest, 'utf8'))
config.package += '.preview'
config.name = '问答预览'
config.features = config.features.filter(f => !['system.fetch', 'system.interconnect'].includes(f.name))
writeFileSync(manifest, JSON.stringify(config))
const app = path.join(tmp, 'src/app.ux')
const script = readFileSync(app, 'utf8')
  .replace("import fetch from '@system.fetch'", "import preview from './preview.js'")
  .replace("import interconnect from '@system.interconnect'", '')
  .replace('fetch, network, storage, interconnect, file,', 'fetch: preview.fetch, network, storage, interconnect: preview.interconnect, file,')
if (script.includes('@system.fetch') || !script.includes('preview.interconnect')) throw Error('预览注入失败')
writeFileSync(app, script)
cpSync(path.join(root, 'tests/preview-device.js'), path.join(tmp, 'src/preview.js'))
execFileSync(path.join(watch, 'node_modules/.bin/aiot'), ['build'], { cwd: tmp, stdio: 'inherit' })
