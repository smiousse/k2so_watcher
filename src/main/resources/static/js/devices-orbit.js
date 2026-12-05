/*
 * K2SO Watcher - network map, constellation layout.
 *
 * Router in the centre, internet and WireGuard above it, access points and switches
 * around it, devices fanned out around their parent. Clusters bloom open on click.
 * The whole drawing is zoomed out when it does not fit the stage.
 */
(function () {
    'use strict';

    const {el, svgEl, iconSvg, fitToStage} = window.K2Map;
    const D = window.K2Devices;
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const LEGEND_RESERVE = 34;
    const MOVE_MS = 600;
    const MIN_W = 1500, MIN_H = 820;
    // Directions for the router's first ring (radians, 0 = right); the top is for entry points.
    const SLOTS = [Math.PI, 0, Math.PI / 2, Math.PI * 0.78, Math.PI * 0.22, Math.PI * 1.2, -Math.PI * 0.2];

    function Orbit(stage, ctx) {
        this.stage = stage;
        this.ctx = ctx;
        this.layer = el('div', 'nm-layer');
        this.svg = svgEl('svg', {class: 'nm-links', 'aria-hidden': 'true'});
        this.gZones = svgEl('g');
        this.gLinks = svgEl('g');
        this.gPulses = svgEl('g');
        this.svg.append(gradients(), this.gZones, this.gLinks, this.gPulses);
        this.nodesBox = el('div', 'nm-nodes');
        this.layer.append(this.svg, this.nodesBox);
        stage.prepend(this.layer);
        this.els = new Map();
        this.pos = new Map();
        this.links = [];
        this.linkEls = [];
    }

    function gradients() {
        const defs = svgEl('defs');
        for (let i = 0; i < 4; i++) {
            const g = svgEl('radialGradient', {id: 'nm-zone-' + i});
            g.append(svgEl('stop', {offset: '0', class: 'zs zs-' + i, 'stop-opacity': '.10'}),
                svgEl('stop', {offset: '1', class: 'zs zs-' + i, 'stop-opacity': '0'}));
            defs.appendChild(g);
        }
        return defs;
    }

    Orbit.prototype.destroy = function () {
        cancelAnimationFrame(this.raf);
        window.K2Map.sizeStage(this.stage, false);
        this.layer.remove();
    };

    /* ---------- Layout ---------- */

    Orbit.prototype.render = function () {
        const {idx, data} = this.ctx;
        if (!idx.root) return;
        window.K2Map.sizeStage(this.stage, true);
        // lay out on at least MIN_W x MIN_H, then zoom out: small screens get a smaller map, not a squashed one
        const W = Math.max(this.stage.clientWidth, MIN_W), H = Math.max(this.stage.clientHeight - LEGEND_RESERVE, MIN_H);
        const g = {unit: Math.min(W / 1.7, H), cx: W / 2, cy: H * 0.46, W, H};
        this.next = new Map();
        this.nextLinks = [];
        this.zones = [];

        const rootKey = 'n:' + idx.root.id;
        this.put(rootKey, g.cx, g.cy, {kind: 'node', node: idx.root});
        this.entries(g, rootKey);

        const kids = idx.children.get(idx.root.id) || [];
        const hubs = kids.filter(idx.isHub).sort((a, b) => this.weight(b) - this.weight(a));
        hubs.forEach((hub, i) => {
            const a = SLOTS[i % SLOTS.length];
            const far = 1 + Math.floor(i / SLOTS.length) * 0.45;
            const x = g.cx + Math.cos(a) * g.unit * 0.62 * far;
            const y = g.cy + Math.sin(a) * g.unit * 0.34 * far;
            this.hub(hub, rootKey, x, y, a, 1, g);
            if (hub.vlan) this.zones.push({x, y, r: g.unit * 0.42, vlan: hub.vlan, dir: a});
        });
        const leaves = kids.filter(n => !idx.isHub(n));
        if (leaves.length) {
            this.fan(idx.root.id, rootKey, leaves, g.cx, g.cy, SLOTS[hubs.length % SLOTS.length], 1, g, 0.24);
        }

        this.pos = this.next;
        this.links = this.nextLinks;
        this.sync();
        this.drawZones(g);
        this.fit();
    };

    Orbit.prototype.weight = function (n) {
        const kids = this.ctx.idx.children.get(n.id) || [];
        return kids.reduce((sum, k) => sum + this.weight(k), kids.length);
    };

    Orbit.prototype.put = function (key, x, y, item, parent, cap) {
        this.next.set(key, {x, y, item, parent, cap});
    };

    Orbit.prototype.entries = function (g, rootKey) {
        const vpn = this.ctx.data.vpn;
        const y = g.cy - g.H * 0.36;
        const ix = vpn ? g.cx - g.W * 0.1 : g.cx;
        this.put('e:internet', ix, y, {kind: 'entry', icon: 'globe', label: 'Internet', sub: 'WAN', cls: 'wan'});
        this.nextLinks.push({a: 'e:internet', b: rootKey, cls: 'wan'});
        if (!vpn) return;
        const vx = g.cx + g.W * 0.1;
        this.put('e:vpn', vx, y, {kind: 'entry', icon: 'shield', label: vpn.name, sub: 'VPN', cls: 'vpn'});
        this.nextLinks.push({a: 'e:vpn', b: rootKey, cls: 'vpn'});
        vpn.peers.forEach((ip, i) => {
            const k = 'p:' + i;
            this.put(k, vx + 170, y - 30 + i * 50, {kind: 'peer', label: ip});
            this.nextLinks.push({a: 'e:vpn', b: k, cls: 'peer'});
        });
    };

    function flatten(dir) {
        return Math.atan2(Math.sin(dir) * 0.55, Math.cos(dir));
    }

    Orbit.prototype.hub = function (hub, parentKey, x, y, dir, level, g) {
        const key = 'n:' + hub.id;
        const kids = this.ctx.idx.children.get(hub.id) || [];
        const subs = kids.filter(this.ctx.idx.isHub);
        const leaves = kids.filter(k => !this.ctx.idx.isHub(k));
        // past the first ring, devices fan out sideways and the caption goes on the other side
        const leafDir = level === 1 ? dir : (Math.cos(dir) >= 0 ? 0 : Math.PI);
        const cap = level > 1 && leaves.length ? (leafDir === 0 ? 'l' : 'r') : null;
        this.put(key, x, y, {kind: 'node', node: hub}, parentKey, cap);
        this.nextLinks.push({a: parentKey, b: key, node: hub});
        if (level > 4) return;
        const n = subs.length;
        const spread = n === 1 ? 0 : Math.min(2.2, 0.9 * n);
        const dist = g.unit * (level === 1 ? 0.34 : 0.26);
        subs.forEach((s, j) => {
            const a = dir + (n === 1 ? 0 : (j / (n - 1) - 0.5) * spread);
            this.hub(s, key, x + Math.cos(a) * dist, y + Math.sin(a) * dist, flatten(a), level + 1, g);
        });
        if (leaves.length) this.fan(hub.id, key, leaves, x, y, leafDir, level, g, null, n > 0);
    };

    /** Fans a parent's devices (and clusters) out in an arc pointing along {@code dir}. */
    Orbit.prototype.fan = function (parentId, parentKey, leaves, px, py, dir, level, g, radius, narrow) {
        // devices plugged straight into the router are few and mostly odd ones: group early
        const items = D.groupLeaves(parentId, leaves, this.ctx.state, parentId === this.ctx.idx.root.id ? 2 : null);
        const n = items.length;
        if (!n) return;
        const big = level === 1;
        const spread = (big ? Math.PI * 1.1 : Math.PI * 0.65) * (narrow ? 0.55 : 1);
        const r = Math.max(g.unit * (radius || (big ? 0.2 : 0.13)), (n - 1) * (big ? 70 : 60) / spread);
        items.forEach((it, i) => {
            const a = dir + (n === 1 ? 0 : (i / (n - 1) - 0.5) * spread);
            const key = itemKey(it);
            const cap = capSide(a);
            const rr = cap === 'b' && i % 2 ? r * 1.3 : r; // stagger captions under neighbours
            this.put(key, px + Math.cos(a) * rr, py + Math.sin(a) * rr, it, parentKey, cap);
            if (it.kind !== 'collapse') this.nextLinks.push({a: parentKey, b: key, node: it.node, item: it});
        });
    };

    function capSide(a) {
        const c = Math.cos(a);
        return c < -0.15 ? 'l' : c > 0.15 ? 'r' : 'b';
    }

    function itemKey(it) {
        return it.kind === 'node' ? 'n:' + it.node.id : (it.kind === 'cluster' ? 'c:' : 'x:') + it.key;
    }

    /* ---------- DOM ---------- */

    Orbit.prototype.sync = function () {
        const seen = new Set();
        this.pos.forEach((p, key) => {
            seen.add(key);
            let node = this.els.get(key);
            const isNew = !node;
            if (isNew) {
                node = this.build(p.item);
                this.els.set(key, node);
                const origin = p.parent && (this.pos.get(p.parent) || null);
                node.style.left = (origin ? origin.x : p.x) + 'px';
                node.style.top = (origin ? origin.y : p.y) + 'px';
                node.classList.add('entering');
                this.nodesBox.appendChild(node);
                void node.offsetWidth;
                node.classList.remove('entering');
            }
            this.paint(node, p.item);
            node.style.left = p.x + 'px';
            node.style.top = p.y + 'px';
            if (p.cap) node.dataset.cap = p.cap; else delete node.dataset.cap;
        });
        this.els.forEach((node, key) => {
            if (seen.has(key)) return;
            this.els.delete(key);
            const back = [...this.pos.values()].find(p => p.item.kind === 'cluster' && node.dataset.group === p.item.key);
            if (back) { node.style.left = back.x + 'px'; node.style.top = back.y + 'px'; }
            node.style.opacity = '0';
            setTimeout(() => node.remove(), 450);
        });
        this.drawLinks();
    };

    Orbit.prototype.build = function (it) {
        const ctx = this.ctx;
        if (it.kind === 'collapse') {
            const b = el('button', 'nm-collapse');
            b.type = 'button';
            b.addEventListener('click', () => { ctx.state.expanded.delete(it.key); this.render(); });
            return b;
        }
        if (it.kind === 'cluster') {
            const b = el('button', 'nm-node nm-cluster');
            b.type = 'button';
            const disc = el('span', 'disc');
            disc.append(iconSvg(D.CATEGORIES[it.cat].icon), el('b', 'count'));
            const cap = el('span', 'cap');
            cap.append(el('span', 'lbl', D.CATEGORIES[it.cat].label), el('span', 'addr'));
            b.append(disc, cap);
            b.addEventListener('click', () => { ctx.state.expanded.add(b.dataset.key); this.render(); });
            return b;
        }
        if (it.kind === 'entry' || it.kind === 'peer') {
            const node = el('div', 'nm-node ' + (it.kind === 'peer' ? 'role-peer' : 'role-entry ' + it.cls));
            const disc = el('span', 'disc');
            disc.appendChild(iconSvg(it.kind === 'peer' ? 'laptop' : it.icon));
            const cap = el('span', 'cap');
            cap.appendChild(el('span', 'lbl', it.label));
            if (it.sub) cap.appendChild(el('span', 'addr', it.sub));
            node.append(disc, cap);
            return node;
        }
        const n = it.node;
        const node = el('a', 'nm-node');
        node.href = '/devices/' + n.id;
        const disc = el('span', 'disc');
        disc.append(iconSvg(n.role === 'ROUTER' ? 'router' : n.role === 'ACCESS_POINT' ? 'ap' : n.role === 'SWITCH' ? 'switch' : D.iconFor(n)),
            el('i', 'st'));
        const cap = el('span', 'cap');
        cap.append(el('span', 'lbl'), el('span', 'addr'));
        node.append(disc, cap);
        const key = 'n:' + n.id;
        D.bindTip(node, () => (this.pos.get(key) || {item: {node: n}}).item.node, ctx, (hovered, on) => this.trace(hovered, on));
        return node;
    };

    /** Refreshes classes and text of an element from its (possibly updated) item. */
    Orbit.prototype.paint = function (node, it) {
        const data = this.ctx.data;
        if (it.kind === 'collapse') {
            node.className = 'nm-collapse ' + D.vlanClass(D.majorityVlan(it.members), data);
            node.textContent = '− ' + D.CATEGORIES[it.cat].label;
            node.dataset.group = it.key;
            return;
        }
        if (it.kind === 'cluster') {
            const on = it.members.filter(m => m.online).length;
            node.className = 'nm-node nm-cluster cat-' + it.cat + ' ' + D.vlanClass(D.majorityVlan(it.members), data);
            node.dataset.key = it.key;
            node.querySelector('.count').textContent = it.members.length;
            node.querySelector('.addr').textContent = on + '/' + it.members.length + ' online';
            node.style.setProperty('--pct', (on / it.members.length * 100) + '%');
            node.setAttribute('aria-label', D.CATEGORIES[it.cat].label + ': ' + it.members.length + ' devices, ' + on + ' online. Expand');
            return;
        }
        if (it.kind !== 'node') return;
        const n = it.node;
        const role = n === this.ctx.idx.root ? 'router' : n.role.toLowerCase().replace('_', '-');
        node.className = 'nm-node role-' + role + ' ' + D.vlanClass(n.vlan, data)
            + (n.online ? '' : ' off') + (n.known ? '' : ' is-unknown');
        node.dataset.id = n.id;
        if (it.group) node.dataset.group = it.group; else delete node.dataset.group;
        node.querySelector('.lbl').textContent = n.name;
        node.querySelector('.addr').textContent = n.ip || '';
        node.setAttribute('aria-label', n.name + (n.ip ? ', ' + n.ip : '') + (n.online ? ', online' : ', offline'));
    };

    /* ---------- Links ---------- */

    Orbit.prototype.linkClass = function (l) {
        if (l.cls) return 'nm-link ' + l.cls;
        const data = this.ctx.data;
        if (l.item && l.item.kind === 'cluster') {
            const off = l.item.members.every(m => !m.online);
            return 'nm-link wireless ' + D.vlanClass(D.majorityVlan(l.item.members), data) + (off ? ' off' : '');
        }
        const n = l.node;
        return 'nm-link ' + (n.link || 'wireless').toLowerCase() + ' ' + D.vlanClass(n.vlan, data)
            + (n.online ? '' : ' off') + (!n.known && n.online ? ' unk' : '')
            + (n.role === 'ACCESS_POINT' || n.role === 'SWITCH' ? ' trunk' : '');
    };

    function anchorOf(node) {
        return node ? {x: parseFloat(node.style.left), y: parseFloat(node.style.top)} : null;
    }

    function currentAnchor(node) {
        if (!node) return null;
        const cs = getComputedStyle(node);
        return {x: parseFloat(cs.left), y: parseFloat(cs.top)};
    }

    function curve(a, b) {
        const mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2, dx = b.x - a.x, dy = b.y - a.y;
        return 'M' + a.x.toFixed(1) + ',' + a.y.toFixed(1) + ' Q' + (mx - dy * 0.12).toFixed(1) + ','
            + (my + dx * 0.12).toFixed(1) + ' ' + b.x.toFixed(1) + ',' + b.y.toFixed(1);
    }

    Orbit.prototype.drawLinks = function () {
        cancelAnimationFrame(this.raf);
        this.gLinks.replaceChildren();
        this.gPulses.replaceChildren();
        this.linkEls = this.links.map(l => {
            const p = svgEl('path', {class: this.linkClass(l)});
            p.dataset.a = l.a;
            p.dataset.b = l.b;
            this.gLinks.appendChild(p);
            return p;
        });
        this.applyFilters();
        const t0 = performance.now();
        const frame = t => {
            this.linkEls.forEach((p, i) => {
                const a = currentAnchor(this.els.get(this.links[i].a));
                const b = currentAnchor(this.els.get(this.links[i].b));
                if (a && b) p.setAttribute('d', curve(a, b));
            });
            if (!reducedMotion && t - t0 < MOVE_MS) this.raf = requestAnimationFrame(frame);
            else this.finishLinks();
        };
        frame(t0);
    };

    Orbit.prototype.finishLinks = function () {
        this.linkEls.forEach((p, i) => {
            const a = anchorOf(this.els.get(this.links[i].a));
            const b = anchorOf(this.els.get(this.links[i].b));
            if (a && b) p.setAttribute('d', curve(a, b));
        });
        if (reducedMotion) return;
        this.linkEls.forEach(p => {
            if (!/wan|vpn|trunk/.test(p.getAttribute('class')) || /\boff\b/.test(p.getAttribute('class'))) return;
            const dot = svgEl('circle', {r: /wan/.test(p.getAttribute('class')) ? '3.5' : '2.5', cx: '-99',
                class: 'nm-pulse' + (/vpn/.test(p.getAttribute('class')) ? ' vpn' : '')});
            dot.appendChild(svgEl('animateMotion', {dur: (2 + Math.random() * 1.5).toFixed(2) + 's',
                repeatCount: 'indefinite', path: p.getAttribute('d')}));
            this.gPulses.appendChild(dot);
        });
    };

    /** Lights the path from a device back to the internet. */
    Orbit.prototype.trace = function (n, on) {
        const chain = new Set(['n:' + n.id, 'e:internet']);
        let cur = n;
        while (cur && cur.parentId != null) {
            chain.add('n:' + cur.parentId);
            cur = this.ctx.idx.byId.get(cur.parentId);
        }
        this.linkEls.forEach(p => p.classList.toggle('hot', on && chain.has(p.dataset.a) && chain.has(p.dataset.b)));
    };

    Orbit.prototype.drawZones = function (g) {
        this.gZones.replaceChildren();
        const labelled = new Set();
        this.zones.forEach(z => {
            const cls = D.vlanClass(z.vlan, this.ctx.data);
            if (cls === 'vlan-none') return;
            const i = cls.replace('vlan-', '');
            this.gZones.appendChild(svgEl('circle', {cx: z.x, cy: z.y, r: z.r, fill: 'url(#nm-zone-' + i + ')'}));
            if (labelled.has(z.vlan)) return;
            labelled.add(z.vlan);
            const v = this.ctx.data.vlans.find(x => x.name === z.vlan);
            const t = svgEl('text', {x: z.x + Math.cos(z.dir) * g.unit * 0.1, y: z.y - z.r * 0.95,
                class: 'nm-zone-label ' + cls, 'text-anchor': 'middle'});
            t.textContent = 'VLAN ' + v.id + ' · ' + v.name + ' · ' + v.cidr;
            this.gZones.appendChild(t);
        });
    };

    /* ---------- Fit and filters ---------- */

    Orbit.prototype.fit = function () {
        const anchors = [];
        this.pos.forEach((p, key) => {
            const node = this.els.get(key);
            if (node && !node.classList.contains('nm-collapse')) anchors.push([node, p.x, p.y]);
        });
        fitToStage(this.stage, this.layer, anchors, LEGEND_RESERVE);
    };

    Orbit.prototype.applyFilters = function () {
        const ctx = this.ctx;
        this.pos.forEach((p, key) => {
            const node = this.els.get(key);
            if (!node) return;
            let dim = false;
            if (p.item.kind === 'node') dim = ctx.isDimmed(p.item.node);
            else if (p.item.kind === 'cluster') dim = ctx.clusterDimmed(p.item.members);
            node.classList.toggle('dim', dim);
        });
        this.linkEls.forEach(path => {
            const target = this.els.get(path.dataset.b);
            path.classList.toggle('dim', !!target && target.classList.contains('dim'));
        });
    };

    D.renderers.constellation = Orbit;
})();
