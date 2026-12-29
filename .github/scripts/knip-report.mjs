import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

// Moving a declaration changes its coordinates, but it is still the same finding.
function findings(report) {
  const rows = [];
  for (const { file, owners, ...categories } of report.issues) {
    for (const [category, issues] of Object.entries(categories)) {
      for (const issue of issues) {
        const names = [issue].flat().map(item => item.name).sort();
        if (!file || !names.length || names.some(name => typeof name !== 'string')) {
          throw new Error('Unexpected Knip issue format');
        }
        rows.push(JSON.stringify([file, category, names]));
      }
    }
  }
  return rows;
}

export function summary(base, before, after) {
  const upstream = findings(before);
  const current = findings(after);
  const remaining = [...upstream];
  const added = [];
  for (const row of current) {
    const index = remaining.indexOf(row);
    if (index < 0) added.push(row);
    else remaining.splice(index, 1);
  }
  const lines = [
    '### Explorer unused code (advisory)',
    '',
    `Merged main ${base.slice(0, 12)} had ${upstream.length} findings. This build has ${current.length}.`,
    `**${added.length} new** · ${remaining.length} removed. Full reports are in the Knip step log.`,
    '',
  ];
  for (const row of added) {
    const [file, category, names] = JSON.parse(row);
    lines.push(`    ${category}  ${file}  ${names.join(' | ')}`.replace(/[\r\n]/g, ' '));
  }
  return lines.join('\n');
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [base, ...paths] = process.argv.slice(2);
  console.log(summary(base, ...paths.map(path => JSON.parse(readFileSync(path, 'utf8')))));
}
