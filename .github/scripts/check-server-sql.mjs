import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

// Take the bridge's complete stdout. The Minecraft log can omit java.util.logging.
export function checkServerSql(log, args) {
  if (!/^\s*-Dhibernia\.traceServerSql=true\s*$/m.test(args)
      || /^\s*-Dhibernia\.traceServerSql=(?!true\s*$)/m.test(args)) {
    throw new Error('Enable -Dhibernia.traceServerSql=true in the test server JVM arguments');
  }
  const lines = log.split(/\r?\n/);
  const markers = lines.flatMap((line, i) =>
    /\[Server\] B6_SQL_(BEGIN|END)\s*$/.test(line) ? [i] : []);
  const [start, end] = markers;
  if (markers.length !== 2 || !lines[start].trim().endsWith('BEGIN')
      || !lines[end].trim().endsWith('END') || end <= start + 1) {
    throw new Error('Expected one complete, nonempty server SQL test window');
  }
  const failures = [];
  for (let i = start + 1; i < end; i++) {
    if (!lines[i].includes('Server thread database checkout')) continue;
    const stack = lines.slice(i + 1, Math.min(end, i + 60))
      .filter(line => /^\s+at /.test(line) && /paradaux|realty|tac5studios/.test(line))
      .filter(line => !/DataSource|getConnection|EnhancerByGuice/.test(line));
    failures.push('line ' + (i + 1) + ' ' + (stack[0]?.trim() ?? 'checkout'));
  }
  if (failures.length) throw new Error(failures.length + ' server-thread checkouts\n' + failures.join('\n'));
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
  checkServerSql(...process.argv.slice(2, 4).map(file => readFileSync(file, 'utf8')));
  console.log('No traced server-thread checkouts within the test window.');
}
