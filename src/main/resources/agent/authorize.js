// Follows the login this page is for, and sends the browser back to the agent once the user answered.
const main = document.querySelector('main');
const { login, request } = main.dataset;
const buttons = [...document.querySelectorAll('button')];

async function follow() {
  let answer;
  try {
    answer = await (await fetch('/oauth/login/' + login)).json();
  } catch {
    setTimeout(follow, 1000); // PCPanel restarts
    return;
  }
  if (answer.state === 'waiting') {
    setTimeout(follow, 500);
    return;
  }
  main.dataset.view = answer.state;
  if (answer.destination) location.replace(answer.destination);
}

async function answer(allow) {
  buttons.forEach(b => b.disabled = true);
  const sent = await fetch('/api/agents/requests/' + request, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ allow, runActions: document.getElementById('run').checked, readValues: document.getElementById('read').checked }),
  }).catch(() => null);
  if (sent?.status === 401) main.dataset.view = 'elsewhere';
  else if (!sent?.ok) buttons.forEach(b => b.disabled = false);
}

if (login) {
  document.getElementById('allow').onclick = () => answer(true);
  document.getElementById('refuse').onclick = () => answer(false);
  // A click meant for what was on the screen before doesn't answer.
  setTimeout(() => buttons.forEach(b => b.disabled = false), 800);
  follow();
}
