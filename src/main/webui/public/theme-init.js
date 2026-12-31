// The chosen theme before the first paint. A file of its own: the page's content security policy runs no inline script.
try {
  const theme = localStorage.getItem('pcpanel.theme');
  if (theme === 'light' || theme === 'dark') document.documentElement.dataset.theme = theme;
} catch { /* no storage */ }
