/* Plays Android's AnimatedVectorDrawable files in the page: groups, clip-paths, trimPath, alpha, stroke width and pathData between two paths with the
   same commands. It does no more than the files may do, so what moves here is what the file says. */
window.avd = (() => {
    const NS = 'http://www.w3.org/2000/svg';
    let ids = 0;
    const attr = (el, name) => el.getAttribute(`android:${name}`);
    const kids = (el, name) => [...el.children].filter((c) => !name || c.tagName === name);

    function curve([x1, y1, x2, y2]) {
        const at = (a, b, t) => 3 * a * (1 - t) ** 2 * t + 3 * b * (1 - t) * t * t + t ** 3;
        return (x) => {
            if (x <= 0 || x >= 1) return Math.max(0, Math.min(1, x));
            let low = 0;
            let high = 1;
            for (let i = 0; i < 24; i += 1) {
                const t = (low + high) / 2;
                if (at(x1, x2, t) < x) low = t;
                else high = t;
            }
            return at(y1, y2, low);
        };
    }
    /* Android's default is accelerate-decelerate */
    const usual = (x) => Math.cos((x + 1) * Math.PI) / 2 + 0.5;

    function transform(s) {
        const n = (key, or = 0) => Number(s[key] ?? or);
        const [px, py] = [n('pivotX'), n('pivotY')];
        return `translate(${n('translateX') + px} ${n('translateY') + py}) rotate(${n('rotation')}) scale(${n('scaleX', 1)} ${n('scaleY', 1)}) translate(${-px} ${-py})`;
    }
    const GROUP = ['pivotX', 'pivotY', 'translateX', 'translateY', 'rotation', 'scaleX', 'scaleY'];
    const PATH = ['pathData', 'fillAlpha', 'strokeAlpha', 'strokeWidth', 'trimPathStart', 'trimPathEnd'];

    /* [colors]: what @color/<name> is. Returns { svg, long, at(ms) } */
    function load(xml, colors) {
        const doc = new DOMParser().parseFromString(xml, 'text/xml');
        const vector = doc.querySelector('vector');
        const svg = document.createElementNS(NS, 'svg');
        svg.setAttribute('viewBox', `0 0 ${attr(vector, 'viewportWidth')} ${attr(vector, 'viewportHeight')}`);
        const color = (value) => (value?.startsWith('@color/') ? colors[value.slice(7)] : value) ?? 'none';
        const parts = {};

        function draw(part) {
            const { el, s, group } = part;
            if (group) {
                el.setAttribute('transform', transform(s));
                return;
            }
            el.setAttribute('d', s.pathData);
            el.setAttribute('fill-opacity', s.fillAlpha ?? 1);
            el.setAttribute('stroke-opacity', s.strokeAlpha ?? 1);
            if (s.strokeWidth) el.setAttribute('stroke-width', s.strokeWidth);
            const [from, to] = [Number(s.trimPathStart ?? 0), Number(s.trimPathEnd ?? 1)];
            if (from === 0 && to === 1) el.removeAttribute('stroke-dasharray');
            else {
                part.length ??= el.getTotalLength();
                el.setAttribute('stroke-dasharray', `0 ${from * part.length} ${(to - from) * part.length} ${part.length * 2}`);
            }
            el.style.visibility = to > from ? '' : 'hidden';
        }
        function build(node, into) {
            let here = into;
            kids(node).forEach((child) => {
                if (child.tagName === 'clip-path') {
                    ids += 1;
                    const clip = document.createElementNS(NS, 'clipPath');
                    clip.id = `avd-clip-${ids}`;
                    clip.innerHTML = `<path d="${attr(child, 'pathData')}"/>`;
                    const g = document.createElementNS(NS, 'g');
                    g.setAttribute('clip-path', `url(#${clip.id})`);
                    here.append(clip, g);
                    here = g;
                    return;
                }
                const group = child.tagName === 'group';
                const el = document.createElementNS(NS, group ? 'g' : 'path');
                const s = Object.fromEntries((group ? GROUP : PATH).map((k) => [k, attr(child, k)]).filter(([, v]) => v !== null));
                if (!group) {
                    el.setAttribute('fill', color(attr(child, 'fillColor')));
                    el.setAttribute('stroke', color(attr(child, 'strokeColor')));
                    el.setAttribute('stroke-linecap', attr(child, 'strokeLineCap') ?? 'butt');
                    el.setAttribute('stroke-linejoin', attr(child, 'strokeLineJoin') ?? 'miter');
                    if (attr(child, 'fillType') === 'evenOdd') el.setAttribute('fill-rule', 'evenodd');
                }
                const part = { el, s, first: { ...s }, group };
                parts[attr(child, 'name') ?? `#${Object.keys(parts).length}`] = part;
                here.append(el);
                if (group) build(child, el);
            });
        }
        build(vector, svg);

        const moves = [...doc.querySelectorAll('target')].flatMap((target) =>
            [...target.querySelectorAll('objectAnimator')].map((a) => {
                const ease = a.querySelector('pathInterpolator');
                return {
                    part: parts[attr(target, 'name')],
                    key: attr(a, 'propertyName'),
                    start: Number(attr(a, 'startOffset') ?? 0),
                    long: Number(attr(a, 'duration')),
                    from: attr(a, 'valueFrom'),
                    to: attr(a, 'valueTo'),
                    shape: attr(a, 'valueType') === 'pathType',
                    ease: ease ? curve(['controlX1', 'controlY1', 'controlX2', 'controlY2'].map((k) => Number(attr(ease, k)))) : usual,
                };
            }),
        );
        moves.sort((a, b) => a.start - b.start);
        const numbers = (d) => d.match(/-?\d*\.?\d+/g).map(Number);
        function at(ms) {
            Object.values(parts).forEach((p) => {
                p.s = { ...p.first };
            });
            moves.forEach((m) => {
                if (ms < m.start) return;
                const t = m.ease(Math.min(1, (ms - m.start) / m.long));
                if (m.shape) {
                    m.a ??= numbers(m.from);
                    m.b ??= numbers(m.to);
                    let i = -1;
                    m.part.s.pathData = m.from.replaceAll(/-?\d*\.?\d+/g, () => {
                        i += 1;
                        return (m.a[i] + (m.b[i] - m.a[i]) * t).toFixed(2);
                    });
                } else m.part.s[m.key] = Number(m.from) + (Number(m.to) - Number(m.from)) * t;
            });
            Object.values(parts).forEach(draw);
        }
        at(0);
        return { svg, long: Math.max(...moves.map((m) => m.start + m.long)), at };
    }
    return { load };
})();
