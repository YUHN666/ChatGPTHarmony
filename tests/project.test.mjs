import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const root = new URL('../', import.meta.url);
const read = file => readFileSync(new URL(file, root), 'utf8');

test('仓库文档中的本地链接与图标可用', () => {
  const docs = readdirSync(new URL('docs/', root)).filter(s => s.endsWith('.md'));
  const files = ['README.md', 'CONTRIBUTING.md', ...docs.map(s => 'docs/' + s)];
  for (const file of files) {
    for (const link of read(file).matchAll(/\]\(([^)]+)\)|(?:href|src)="([^"]+)"/g)) {
      const target = link[1] || link[2];
      if (/^(https?:|#)/.test(target)) continue;
      const path = new URL(target, new URL(file, root));
      assert.ok(path.href.startsWith(root.href) && existsSync(path), file + ' → ' + target);
    }
  }
});

test('仓库构建配置不内嵌个人签名材料', () => {
  for (const file of ['build-profile.json5', 'entry/build-profile.json5']) {
    const privateField = /["']?(?:storePassword|keyPassword|keyAlias|storeFile|certpath|profile)["']?\s*:/i;
    // Do not include the contents of a signing profile in an assertion message.
    assert.equal(privateField.test(read(file)), false, file + ' 含有本机签名配置，请检查后再分享');
  }
});

test('Git 跟踪范围排除本机签名、缓存、安装包和数据库', {
  skip: !existsSync(new URL('.git', root)) && '源码归档不包含 Git 索引'
}, () => {
  const git = (...args) => execFileSync('git', args, { cwd: fileURLToPath(root), encoding: 'utf8' });
  const denied = /(^|\/)(?:\.sign(?:ing)?|\.idea|\.hvigor|build|dist|oh_modules|node_modules)\/|(?:^|\/)(?:local\.properties|\.env)|\.(?:p12|pfx|jks|keystore|cer|csr|pem|key|p7b|hap|app|db|sqlite|zip)$/i;
  const tracked = git('ls-files', '-z').split('\0').filter(name => name && name !== '.env.example');
  assert.deepEqual(tracked.filter(name => denied.test(name)), []);
  const samples = ['.sign/key', 'dist/app.zip', 'sample.p12', 'device.p7b', 'app.hap', '.env.local',
    'local.properties', 'entry/build/output', 'data/chat.db', '.idea/workspace.xml'];
  const ignored = git('check-ignore', '--no-index', '--', ...samples).trim().split(/\r?\n/);
  assert.deepEqual(ignored, samples);
});
