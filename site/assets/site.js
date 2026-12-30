/* Plays the look's own launch file in the large mark, on arrival and on each change. Without it the page works the same, only still. */
(() => {
    const root = document.documentElement;
    const mark = document.querySelector('.mark');
    const form = document.querySelector('form');
    const calm = matchMedia('(prefers-reduced-motion: reduce)');
    const files = {};
    let turn = 0;

    async function play() {
        const name = form.elements.look.value;
        turn += 1;
        const mine = turn;
        root.classList.remove('playing');
        mark.querySelectorAll('.show').forEach((old) => old.remove());
        if (calm.matches) return;
        files[name] ??= fetch(`assets/svg/${name}/neiro_splash.xml`).then((r) => (r.ok ? r.text() : Promise.reject(new Error(r.status))));
        const xml = await files[name];
        if (mine !== turn) return;
        const show = window.avd.load(xml, { neiro_splash_ink: '#fff', neiro_splash_background: '#00796b' });
        show.svg.classList.add('show');
        mark.append(show.svg);
        root.classList.add('playing');
        const start = performance.now();
        const step = (now) => {
            if (mine !== turn) return;
            const ms = Math.max(0, now - start);
            show.at(Math.min(ms, show.long));
            if (ms < show.long) {
                requestAnimationFrame(step);
                return;
            }
            /* The small mark grows into the large one, whose lines run on */
            const grow = { swell: 1.38, cut: innerWidth > 999 ? 1.19 : 1 }[name] ?? 1;
            root.classList.remove('playing');
            show.svg.animate(
                [
                    { opacity: 1, transform: 'none' },
                    { opacity: 0, transform: `scale(${grow})` },
                ],
                { duration: 180, easing: 'ease-out' },
            ).onfinish = () => show.svg.remove();
        };
        requestAnimationFrame(step);
    }
    form.addEventListener('change', play);
    mark.addEventListener('click', play);
    play().catch(() => root.classList.remove('playing'));
})();

/* The button gets the newest release's APK, for every processor. Without a script or an answer it goes to the release's page */
fetch('https://api.github.com/repos/hazptr/neiro/releases/latest')
    .then((r) => (r.ok ? r.json() : Promise.reject(new Error(r.status))))
    .then((release) => {
        const apk = release.assets.find((a) => a.name === `neiro-${release.tag_name}.apk`);
        if (!apk) return;
        document.getElementById('download').href = apk.browser_download_url;
        document.getElementById('facts').prepend(`${release.tag_name.replace('v', 'Version ')}. `);
    })
    .catch(() => {});
