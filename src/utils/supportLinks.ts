export const SUPPORT_EMAIL = 'aakashpriyadarshii@gmail.com';
export const REPO_URL = 'https://github.com/AkashPriyadarshii/kharcha';
export const WEBSITE_URL = 'https://kharcha-site.vercel.app/';
export const SUPPORT_PROJECT_URL = 'https://buymeacoffee.com/akashpriyadarshi';

export const MAX_REPORT_URL_LENGTH = 8000;

export function buildPrefilledBody(diagnosticsText: string): string {
  return [
    '### What happened',
    '<!-- describe the bug -->',
    '',
    '### Steps to reproduce',
    '1.',
    '2.',
    '',
    '---',
    diagnosticsText,
  ].join('\n');
}

export function buildIssueUrl(versionLabel: string, diagnosticsText: string): string {
  const params = new URLSearchParams({
    template: 'bug_report.yml',
    title: `Bug: ${versionLabel}`,
    body: buildPrefilledBody(diagnosticsText),
  });
  const url = `${REPO_URL}/issues/new?${params.toString()}`;
  if (url.length > MAX_REPORT_URL_LENGTH) {
    throw new Error('Report is too long to open as a GitHub issue URL');
  }
  return url;
}

export function buildMailto(versionLabel: string, diagnosticsText: string): string {
  const params = new URLSearchParams({
    subject: `${versionLabel} — <one-line summary>`,
    body: buildPrefilledBody(diagnosticsText),
  });
  const url = `mailto:${SUPPORT_EMAIL}?${params.toString()}`;
  if (url.length > MAX_REPORT_URL_LENGTH) {
    throw new Error('Report is too long to open in a mail app');
  }
  return url;
}
