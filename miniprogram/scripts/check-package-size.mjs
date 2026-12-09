/**
 * 主包体积校验（T077，SC-107 稳定性预算）。
 *
 * 微信小程序主包上限 2MB：本脚本统计 dist 中主包文件（根目录文件 + pages/common/**）
 * 的总字节数，超预算以非 0 退出码阻断 CI；分包体积仅打印，不参与判定。
 *
 * 用法：npm run build:weapp && npm run check:size
 */
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'

const DIST = join(process.cwd(), 'dist')
const MAIN_LIMIT_BYTES = 2 * 1024 * 1024
const SUB_PACKAGE_ROOTS = ['pages/parent', 'pages/teacher']

function walk(dir, files = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) {
      walk(full, files)
    } else {
      files.push(full)
    }
  }
  return files
}

function sizeOf(files) {
  return files.reduce((sum, file) => sum + statSync(file).size, 0)
}

function isSubPackage(file) {
  const rel = relative(DIST, file).split('\\').join('/')
  return SUB_PACKAGE_ROOTS.some((root) => rel.startsWith(`${root}/`))
}

let files
try {
  files = walk(DIST)
} catch (err) {
  console.error(`未找到构建产物 ${DIST}，请先执行 npm run build:weapp`)
  process.exit(1)
}

const mainFiles = files.filter((file) => !isSubPackage(file))
const subFiles = files.filter(isSubPackage)
const mainBytes = sizeOf(mainFiles)
const subBytes = sizeOf(subFiles)

const mb = (bytes) => `${(bytes / 1024 / 1024).toFixed(2)} MB`
console.log(`主包：${mb(mainBytes)}（上限 ${mb(MAIN_LIMIT_BYTES)}，${mainFiles.length} 个文件）`)
console.log(`分包：${mb(subBytes)}（${subFiles.length} 个文件）`)

if (mainBytes > MAIN_LIMIT_BYTES) {
  console.error('主包超限：请将页面/依赖下沉到 pages/parent 或 pages/teacher 分包')
  process.exit(1)
}
