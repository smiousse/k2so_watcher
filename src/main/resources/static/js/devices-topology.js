/*
 * K2SO Watcher - network map, topology layout.
 *
 * Reads left to right: entry points, router, then one band per VLAN in which each
 * access point or switch leads to its devices (chips) and to the gear behind it.
 * Links are drawn as circuit traces once the page has laid the cards out.
 */
(function () {
    'use strict';

    const {el, svgEl, iconSvg, circuit, relBox} = window.K2Map;
    const D = window.K2Devices;
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    function Topology(stage, ctx) {
        this.stage = stage;
        this.ctx = ctx;
        this.root = el('div', 'topo');
        this.svg = svgEl('svg', {class: 'topo-links', 'aria-hidden': 'true'});
        this.root.appendChild(this.svg);
        stage.prepend(this.root);
        this.resize = new ResizeObserver(() => this.scheduleLinks());
        this.resize.observe(this.root);
    }

    Topology.prototype.destroy = function () {
        this.resize.disconnect();
        cancelAnimationFrame(this.raf);
        this.root.remove();
    };

    /* ---------- Cards and chips ---------- */

    function card(tag, cls, icon, title, sub) {
        const c = el(tag, 'topo-card ' + cls);
        const text = el('span', 't');
        text.appendChild(el('b', null, title));
        if (sub) text.appendChild(el('small', null, sub));
        c.append(iconSvg(icon), text);
        return c;
    }

    Topology.prototype.deviceCard = function (n, cls) {
        const icon = n.role === 'ROUTER' ? 'router' : n.role === 'ACCESS_POINT' ? 'ap' : n.role === 'SWITCH' ? 'switch' : D.iconFor(n);
        const c = card('a', cls + ' ' + D.vlanClass(n.vlan, this.ctx.data) + (n.online ? '' : ' off'),
            icon, n.name, [n.ip, n.link && n.link.toLowerCase()].filter(Boolean).join(' · '));
        c.href = '/devices/' + n.id;
        c.dataset.id = n.id;
        c.appendChild(el('i', 'st'));
        D.bindTip(c, n, this.ctx);
        return c;
    };

    Topology.prototype.chip = function (n) {
        const c = el('a', 'topo-chip ' + D.vlanClass(n.vlan, this.ctx.data) + (n.online ? '' : ' off')
            + (n.known ? '' : ' is-unknown') + (n.role === 'SERVER' ? ' server' : ''));
        c.href = '/devices/' + n.id;
        c.dataset.id = n.id;
        const t = el('span', 't');
        t.append(el('b', null, n.name), el('small', null, n.ip || n.mac));
        c.append(iconSvg(D.iconFor(n)), t, el('i', 'st'));
        c.classList.toggle('dim', this.ctx.isDimmed(n));
        D.bindTip(c, n, this.ctx);
        return c;
    };

    Topology.prototype.clusterChip = function (it) {
        const cat = D.CATEGORIES[it.cat];
        const on = it.members.filter(n => n.online).length;
        const c = el('button', 'topo-chip topo-cluster cat-' + it.cat + ' ' + D.vlanClass(D.majorityVlan(it.members), this.ctx.data));
        c.type = 'button';
        const t = el('span', 't');
        const dots = el('span', 'dots');
        it.members.forEach(n => dots.appendChild(el('i', n.online ? 'on' : null)));
        t.append(el('b', null, cat.label), el('small', null, on + '/' + it.members.length + ' online'), dots);
        c.append(iconSvg(cat.icon), t, el('span', 'n', '×' + it.members.length));
        c.setAttribute('aria-label', cat.label + ': ' + it.members.length + ' devices, ' + on + ' online. Expand');
        c.classList.toggle('dim', this.ctx.clusterDimmed(it.members));
        c.addEventListener('click', () => { this.ctx.state.expanded.add(it.key); this.render(); });
        return c;
    };

    Topology.prototype.bay = function (parentId, leaves) {
        const bay = el('div', 'topo-bay');
        D.groupLeaves(parentId, leaves, this.ctx.state).forEach(it => {
            if (it.kind === 'cluster') {
                bay.appendChild(this.clusterChip(it));
            } else if (it.kind === 'collapse') {
                const b = el('button', 'topo-collapse ' + D.vlanClass(D.majorityVlan(it.members), this.ctx.data),
                    '− ' + D.CATEGORIES[it.cat].label);
                b.type = 'button';
                b.addEventListener('click', () => { this.ctx.state.expanded.delete(it.key); this.render(); });
                bay.appendChild(b);
            } else {
                bay.appendChild(this.chip(it.node));
            }
        });
        return bay.childElementCount ? bay : null;
    };

    /** A hub (access point, switch, server with VMs) with its devices and the hubs behind it. */
    Topology.prototype.branch = function (hub, level) {
        const {idx} = this.ctx;
        const b = el('div', 'topo-branch');
        const hubBox = el('div', 'topo-hub');
        hubBox.appendChild(this.deviceCard(hub, 'hub'));
        const right = el('div', 'topo-right');
        const kids = idx.children.get(hub.id) || [];
        const bay = this.bay(hub.id, kids.filter(k => !idx.isHub(k)));
        if (bay) right.appendChild(bay);
        const subs = kids.filter(idx.isHub);
        if (subs.length && level < 5) {
            const sub = el('div', 'topo-sub');
            subs.forEach(s => sub.appendChild(this.branch(s, level + 1)));
            right.appendChild(sub);
        }
        b.append(hubBox, right);
        return b;
    };

    /* ---------- Render ---------- */

    Topology.prototype.render = function () {
        const {idx, data} = this.ctx;
        this.root.replaceChildren(this.svg);
        if (!idx.root) return;

        const entry = el('div', 'topo-col topo-entry');
        const wan = card('div', 'wan', 'globe', 'Internet', 'WAN');
        wan.dataset.entry = 'internet';
        entry.appendChild(wan);
        if (data.vpn) {
            const vpn = card('div', 'vpn', 'shield', data.vpn.name, 'VPN');
            vpn.dataset.entry = 'vpn';
            const peers = el('span', 'peers');
            data.vpn.peers.forEach(p => peers.appendChild(el('span', null, p)));
            vpn.appendChild(peers);
            entry.appendChild(vpn);
        }
        const core = el('div', 'topo-col topo-core');
        core.appendChild(this.deviceCard(idx.root, 'router'));

        const lanes = el('div', 'topo-lanes');
        const kids = idx.children.get(idx.root.id) || [];
        const vlanNames = data.vlans.map(v => v.name).concat([null]);
        vlanNames.forEach(name => {
            const hubs = kids.filter(n => idx.isHub(n) && (n.vlan || null) === name);
            const leaves = kids.filter(n => !idx.isHub(n) && (n.vlan || null) === name);
            if (!hubs.length && !leaves.length) return;
            lanes.appendChild(this.lane(name, hubs, leaves));
        });
        this.root.append(entry, core, lanes);
        this.scheduleLinks();
    };

    Topology.prototype.lane = function (name, hubs, leaves) {
        const {data, idx} = this.ctx;
        const v = data.vlans.find(x => x.name === name);
        const lane = el('section', 'topo-lane ' + D.vlanClass(name, data));
        lane.classList.toggle('dim', !!name && this.ctx.state.hiddenVlans.has(name));
        const members = data.nodes.filter(n => (n.vlan || null) === name && n.role !== 'ROUTER' && !n.stale);
        const head = el('header', null, v ? 'VLAN ' + v.id + ' · ' + v.name : 'Other addresses');
        if (v) head.appendChild(el('span', null, v.cidr));
        head.appendChild(el('span', null, members.filter(n => n.online).length + '/' + members.length + ' online'));
        lane.appendChild(head);
        hubs.forEach(h => lane.appendChild(this.branch(h, 1)));
        if (leaves.length) { // plugged straight into the router
            const b = el('div', 'topo-branch');
            const hubBox = el('div', 'topo-hub');
            const direct = card('div', 'hub direct', 'router', 'Router ports', idx.root.name);
            direct.dataset.direct = 'true';
            hubBox.appendChild(direct);
            const right = el('div', 'topo-right');
            const bay = this.bay(idx.root.id, leaves);
            if (bay) right.appendChild(bay);
            b.append(hubBox, right);
            lane.appendChild(b);
        }
        return lane;
    };

    /* ---------- Links ---------- */

    Topology.prototype.scheduleLinks = function () {
        cancelAnimationFrame(this.raf);
        this.raf = requestAnimationFrame(() => this.drawLinks());
    };

    Topology.prototype.drawLinks = function () {
        const box = node => relBox(node, this.root);
        this.svg.replaceChildren();
        const add = (d, cls, pulse) => {
            const p = svgEl('path', {d, class: 'topo-link ' + cls});
            this.svg.appendChild(p);
            if (pulse && !reducedMotion) {
                const dot = svgEl('circle', {r: '3', cx: '-99', class: 'topo-pulse' + (/vpn/.test(cls) ? ' vpn' : '')});
                dot.appendChild(svgEl('animateMotion', {dur: (2.2 + Math.random()).toFixed(2) + 's', repeatCount: 'indefinite', path: d}));
                this.svg.appendChild(dot);
            }
        };
        const routerCard = this.root.querySelector('.topo-core .topo-card');
        if (!routerCard) return;
        const R = box(routerCard);
        this.root.querySelectorAll('[data-entry]').forEach((c, i) => {
            const E = box(c);
            add(circuit(E.r, E.cy, R.l, R.cy + (i ? 16 : -16), (E.r + R.l) / 2), c.dataset.entry === 'vpn' ? 'vpn' : 'wan', true);
        });
        const lanes = this.root.querySelector('.topo-lanes');
        const trunkX = R.r + Math.max(16, (box(lanes).l - R.r) / 2);
        this.root.querySelectorAll('.topo-lanes > .topo-lane > .topo-branch > .topo-hub > .topo-card').forEach((c, i) => {
            const H = box(c);
            add(circuit(R.r, R.cy + Math.min(i, 4) * 4 - 8, H.l, H.cy, trunkX + i * 3), this.linkVlan(c) + ' wired', true);
        });
        this.root.querySelectorAll('.topo-branch').forEach(branch => {
            const hub = branch.querySelector(':scope > .topo-hub > .topo-card');
            const H = box(hub);
            const cls = this.linkVlan(hub);
            const bay = branch.querySelector(':scope > .topo-right > .topo-bay');
            if (bay) {
                const B = box(bay);
                const x = B.l - 10;
                add('M' + H.r + ',' + H.cy + ' H' + x, cls + ' ' + (hub.classList.contains('direct') ? 'wired' : 'wireless'), false);
                add('M' + x + ',' + (B.t + 8) + ' V' + (B.b - 8), cls + ' rail', false);
                this.svg.appendChild(svgEl('circle', {cx: H.r, cy: H.cy, r: '3.5', class: 'topo-port ' + cls}));
            }
            branch.querySelectorAll(':scope > .topo-right > .topo-sub > .topo-branch > .topo-hub > .topo-card').forEach(sub => {
                const S = box(sub);
                add(circuit(H.r, H.cy, S.l, S.cy, H.r + 18), this.linkVlan(sub) + ' wired', false);
            });
        });
    };

    Topology.prototype.linkVlan = function (cardEl) {
        const m = /\bvlan-(\w+)/.exec(cardEl.className);
        return m ? 'vlan-' + m[1] : 'vlan-none';
    };

    D.renderers.topology = Topology;
})();
