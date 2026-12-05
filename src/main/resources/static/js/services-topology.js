/*
 * K2SO Watcher - services map, topology layout.
 *
 * K2SO on the left, one row per host, each host leading to its services as chips.
 * A chip opens the local URL; its green globe opens the public one. Status and search
 * work as in the constellation: the chips are registered in map.serviceNodes.
 */
(function () {
    'use strict';

    const {el, svgEl, circuit, relBox} = window.K2Map;
    const S = window.K2Services;
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    function hostCard(host) {
        const c = el('div', 'topo-card hub svc-kind-' + host.kind);
        c.dataset.host = host.id;
        const t = el('span', 't');
        t.append(el('b', null, host.name), el('small', null, host.ip + ' · ' + host.kindLabel));
        c.append(S.icon(host.iconUrl), t);
        return c;
    }

    function serviceChip(svc, host) {
        const chip = el('div', 'topo-chip svc-chip svc-kind-' + host.kind);
        chip.dataset.search = S.searchText(svc, host);
        const main = S.externalLink('main', svc.url, 'Open ' + svc.name + ' (' + S.shortUrl(svc.url) + ') in a new tab');
        const t = el('span', 't');
        t.append(el('b', null, svc.name), el('small', null, S.shortUrl(svc.url)));
        main.append(S.icon(svc.iconUrl), t);
        chip.append(main, el('i', 'st'));
        if (svc.publicUrl) chip.appendChild(S.publicBadge(svc));
        return chip;
    }

    function drawLinks(root, svg) {
        svg.replaceChildren();
        const core = root.querySelector('.topo-core .topo-card');
        if (!core) return;
        const box = n => relBox(n, root);
        const C = box(core);
        const add = (d, cls, pulse) => {
            svg.appendChild(svgEl('path', {d, class: 'topo-link ' + cls}));
            if (!pulse || reducedMotion) return;
            const dot = svgEl('circle', {r: '2.5', cx: '-99', class: 'topo-pulse'});
            dot.appendChild(svgEl('animateMotion', {dur: (2.4 + Math.random()).toFixed(2) + 's', repeatCount: 'indefinite', path: d}));
            svg.appendChild(dot);
        };
        const hubs = root.querySelectorAll('.topo-branch > .topo-hub > .topo-card');
        const lanes = root.querySelector('.topo-lanes');
        const trunkX = C.r + Math.max(16, (box(lanes).l - C.r) / 2);
        hubs.forEach((hub, i) => {
            const H = box(hub);
            add(circuit(C.r, C.cy, H.l, H.cy, trunkX + Math.min(i, 6) * 3), 'svc wired', true);
            const bay = hub.closest('.topo-branch').querySelector('.topo-bay');
            if (!bay) return;
            const B = box(bay);
            const x = B.l - 10;
            add('M' + H.r + ',' + H.cy + ' H' + x, 'svc', false);
            add('M' + x + ',' + (B.t + 8) + ' V' + (B.b - 8), 'svc rail', false);
            svg.appendChild(svgEl('circle', {cx: H.r, cy: H.cy, r: '3.5', class: 'topo-port svc'}));
        });
    }

    /** Draws the services as a topology inside the map's stage. */
    S.renderTopology = function (map) {
        const root = el('div', 'topo topo-services');
        const svg = svgEl('svg', {class: 'topo-links', 'aria-hidden': 'true'});
        const core = el('div', 'topo-col topo-core');
        const coreCard = el('div', 'topo-card router k2so');
        const brand = el('strong', null, 'K2');
        brand.appendChild(el('span', null, 'SO'));
        coreCard.append(brand, el('small', null, 'Homelab'));
        core.appendChild(coreCard);

        const lanes = el('div', 'topo-lanes');
        const lane = el('section', 'topo-lane svc-lane');
        map.data.hosts.forEach(host => {
            const branch = el('div', 'topo-branch');
            const hub = el('div', 'topo-hub');
            hub.appendChild(hostCard(host));
            const right = el('div', 'topo-right');
            const bay = el('div', 'topo-bay');
            host.services.forEach(svc => {
                const chip = serviceChip(svc, host);
                bay.appendChild(chip);
                map.serviceNodes.set(String(svc.id), chip);
            });
            if (bay.childElementCount) right.appendChild(bay);
            branch.append(hub, right);
            lane.appendChild(branch);
        });
        lanes.appendChild(lane);
        root.append(svg, core, lanes);
        map.stage.insertBefore(root, map.stage.firstChild);

        let raf = 0;
        const observer = new ResizeObserver(() => {
            cancelAnimationFrame(raf);
            raf = requestAnimationFrame(() => drawLinks(root, svg));
        });
        observer.observe(root);
        map.onTopologyClear = () => {
            observer.disconnect();
            cancelAnimationFrame(raf);
            map.onTopologyClear = null;
        };
    };
})();
