// Runs before the page is drawn, so that the dark mode does not begin with a white flash. The button is in src/ui.tsx.
function chosenTheme() {
  try {
    document.documentElement.dataset.theme = localStorage.getItem('theme') === 'dark' ? 'dark' : 'light'
  } catch {
    // This browser is set to remember nothing, so it stays light.
  }
}
chosenTheme()
// Another tab of the site was switched.
addEventListener('storage', (e) => { if (e.key === 'theme' || e.key === null) chosenTheme() })
