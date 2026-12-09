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
  // GitHub issue forms prefill by field id: `diagnostics` maps to the
  // diagnostics textarea in .github/ISSUE_TEMPLATE/bug_report.yml.
  const params = new URLSearchParams({
    template: 'bug_report.yml',
    title: `Bug: ${versionLabel}`,
    diagnostics: diagnosticsText,
  });
  const url = `${REPO_URL}/issues/new?${params.toString()}`;
  if (url.length > MAX_REPORT_URL_LENGTH) {
    throw new Error('Report is too long to open as a GitHub issue URL');
  }
  return url;
}

export function buildMailto(versionLabel: string, diagnosticsText: string): string {
  // RFC 6068: mailto query values use %20 for spaces, not URLSearchParams' '+'.
  const subject = encodeURIComponent(`${versionLabel} — <one-line summary>`);
  const body = encodeURIComponent(buildPrefilledBody(diagnosticsText));
  const url = `mailto:${SUPPORT_EMAIL}?subject=${subject}&body=${body}`;
  if (url.length > MAX_REPORT_URL_LENGTH) {
    throw new Error('Report is too long to open in a mail app');
  }
  return url;
}
