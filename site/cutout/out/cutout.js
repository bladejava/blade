// cutout/node_modules/preact/dist/preact.module.js
var e, t, n, r, i, a, o, s, c, l, u, d, f = {}, p = [], m = /acit|ex(?:s|g|n|p|$)|rph|grid|ows|mnc|ntw|ine[ch]|zoo|^ord|itera/i, h = Array.isArray;
function g(e, t) {
	for (var n in t) e[n] = t[n];
	return e;
}
function _(e) {
	e && e.parentNode && e.parentNode.removeChild(e);
}
function v(t, n, r) {
	var i, a, o, s = {};
	for (o in n) o == "key" ? i = n[o] : o == "ref" ? a = n[o] : s[o] = n[o];
	if (arguments.length > 2 && (s.children = arguments.length > 3 ? e.call(arguments, 2) : r), typeof t == "function" && t.defaultProps != null) for (o in t.defaultProps) s[o] === void 0 && (s[o] = t.defaultProps[o]);
	return y(t, s, i, a, null);
}
function y(e, r, i, a, o) {
	var s = {
		type: e,
		props: r,
		key: i,
		ref: a,
		__k: null,
		__: null,
		__b: 0,
		__e: null,
		__c: null,
		constructor: void 0,
		__v: o ?? ++n,
		__i: -1,
		__u: 0
	};
	return o == null && t.vnode != null && t.vnode(s), s;
}
function b(e) {
	return e.children;
}
function x(e, t) {
	this.props = e, this.context = t;
}
function S(e, t) {
	if (t == null) return e.__ ? S(e.__, e.__i + 1) : null;
	for (var n; t < e.__k.length; t++) if ((n = e.__k[t]) != null && n.__e != null) return n.__e;
	return typeof e.type == "function" ? S(e) : null;
}
function C(e) {
	var t, n;
	if ((e = e.__) != null && e.__c != null) {
		for (e.__e = e.__c.base = null, t = 0; t < e.__k.length; t++) if ((n = e.__k[t]) != null && n.__e != null) {
			e.__e = e.__c.base = n.__e;
			break;
		}
		return C(e);
	}
}
function w(e) {
	(!e.__d && (e.__d = !0) && r.push(e) && !T.__r++ || i != t.debounceRendering) && ((i = t.debounceRendering) || a)(T);
}
function T() {
	for (var e, n, i, a, s, c, l, u = 1; r.length;) r.length > u && r.sort(o), e = r.shift(), u = r.length, e.__d && (i = void 0, a = void 0, s = (a = (n = e).__v).__e, c = [], l = [], n.__P && ((i = g({}, a)).__v = a.__v + 1, t.vnode && t.vnode(i), M(n.__P, i, a, n.__n, n.__P.namespaceURI, 32 & a.__u ? [s] : null, c, s ?? S(a), !!(32 & a.__u), l), i.__v = a.__v, i.__.__k[i.__i] = i, re(c, i, l), a.__e = a.__ = null, i.__e != s && C(i)));
	T.__r = 0;
}
function ee(e, t, n, r, i, a, o, s, c, l, u) {
	var d, m, h, g, _, v, y, b = r && r.__k || p, x = t.length;
	for (c = E(n, t, b, c, x), d = 0; d < x; d++) (h = n.__k[d]) != null && (m = h.__i == -1 ? f : b[h.__i] || f, h.__i = d, v = M(e, h, m, i, a, o, s, c, l, u), g = h.__e, h.ref && m.ref != h.ref && (m.ref && oe(m.ref, null, h), u.push(h.ref, h.__c || g, h)), _ == null && g != null && (_ = g), (y = !!(4 & h.__u)) || m.__k === h.__k ? c = D(h, c, e, y) : typeof h.type == "function" && v !== void 0 ? c = v : g && (c = g.nextSibling), h.__u &= -7);
	return n.__e = _, c;
}
function E(e, t, n, r, i) {
	var a, o, s, c, l, u = n.length, d = u, f = 0;
	for (e.__k = Array(i), a = 0; a < i; a++) (o = t[a]) != null && typeof o != "boolean" && typeof o != "function" ? (c = a + f, (o = e.__k[a] = typeof o == "string" || typeof o == "number" || typeof o == "bigint" || o.constructor == String ? y(null, o, null, null, null) : h(o) ? y(b, { children: o }, null, null, null) : o.constructor == null && o.__b > 0 ? y(o.type, o.props, o.key, o.ref ? o.ref : null, o.__v) : o).__ = e, o.__b = e.__b + 1, s = null, (l = o.__i = te(o, n, c, d)) != -1 && (d--, (s = n[l]) && (s.__u |= 2)), s == null || s.__v == null ? (l == -1 && (i > u ? f-- : i < u && f++), typeof o.type != "function" && (o.__u |= 4)) : l != c && (l == c - 1 ? f-- : l == c + 1 ? f++ : (l > c ? f-- : f++, o.__u |= 4))) : e.__k[a] = null;
	if (d) for (a = 0; a < u; a++) (s = n[a]) != null && !(2 & s.__u) && (s.__e == r && (r = S(s)), se(s, s));
	return r;
}
function D(e, t, n, r) {
	var i, a;
	if (typeof e.type == "function") {
		for (i = e.__k, a = 0; i && a < i.length; a++) i[a] && (i[a].__ = e, t = D(i[a], t, n, r));
		return t;
	}
	e.__e != t && (r && (t && e.type && !t.parentNode && (t = S(e)), n.insertBefore(e.__e, t || null)), t = e.__e);
	do
		t &&= t.nextSibling;
	while (t != null && t.nodeType == 8);
	return t;
}
function O(e, t) {
	return t ||= [], e == null || typeof e == "boolean" || (h(e) ? e.some(function(e) {
		O(e, t);
	}) : t.push(e)), t;
}
function te(e, t, n, r) {
	var i, a, o, s = e.key, c = e.type, l = t[n], u = l != null && !(2 & l.__u);
	if (l === null && e.key == null || u && s == l.key && c == l.type) return n;
	if (r > +!!u) {
		for (i = n - 1, a = n + 1; i >= 0 || a < t.length;) if ((l = t[o = i >= 0 ? i-- : a++]) != null && !(2 & l.__u) && s == l.key && c == l.type) return o;
	}
	return -1;
}
function k(e, t, n) {
	t[0] == "-" ? e.setProperty(t, n ?? "") : e[t] = n == null ? "" : typeof n != "number" || m.test(t) ? n : n + "px";
}
function A(e, t, n, r, i) {
	var a, o;
	e: if (t == "style") {
		if (typeof n == "string") e.style.cssText = n;
		else {
			if (typeof r == "string" && (e.style.cssText = r = ""), r) for (t in r) n && t in n || k(e.style, t, "");
			if (n) for (t in n) r && n[t] == r[t] || k(e.style, t, n[t]);
		}
	} else if (t[0] == "o" && t[1] == "n") a = t != (t = t.replace(s, "$1")), o = t.toLowerCase(), t = o in e || t == "onFocusOut" || t == "onFocusIn" ? o.slice(2) : t.slice(2), e.l ||= {}, e.l[t + a] = n, n ? r ? n.u = r.u : (n.u = c, e.addEventListener(t, a ? u : l, a)) : e.removeEventListener(t, a ? u : l, a);
	else {
		if (i == "http://www.w3.org/2000/svg") t = t.replace(/xlink(H|:h)/, "h").replace(/sName$/, "s");
		else if (t != "width" && t != "height" && t != "href" && t != "list" && t != "form" && t != "tabIndex" && t != "download" && t != "rowSpan" && t != "colSpan" && t != "role" && t != "popover" && t in e) try {
			e[t] = n ?? "";
			break e;
		} catch {}
		typeof n == "function" || (n == null || !1 === n && t[4] != "-" ? e.removeAttribute(t) : e.setAttribute(t, t == "popover" && n == 1 ? "" : n));
	}
}
function j(e) {
	return function(n) {
		if (this.l) {
			var r = this.l[n.type + e];
			if (n.t == null) n.t = c++;
			else if (n.t < r.u) return;
			return r(t.event ? t.event(n) : n);
		}
	};
}
function M(e, n, r, i, a, o, s, c, l, u) {
	var d, f, p, m, v, y, S, C, w, T, E, D, O, te, k, A, j, M = n.type;
	if (n.constructor != null) return null;
	128 & r.__u && (l = !!(32 & r.__u), o = [c = n.__e = r.__e]), (d = t.__b) && d(n);
	e: if (typeof M == "function") try {
		if (C = n.props, w = "prototype" in M && M.prototype.render, T = (d = M.contextType) && i[d.__c], E = d ? T ? T.props.value : d.__ : i, r.__c ? S = (f = n.__c = r.__c).__ = f.__E : (w ? n.__c = f = new M(C, E) : (n.__c = f = new x(C, E), f.constructor = M, f.render = ce), T && T.sub(f), f.props = C, f.state || (f.state = {}), f.context = E, f.__n = i, p = f.__d = !0, f.__h = [], f._sb = []), w && f.__s == null && (f.__s = f.state), w && M.getDerivedStateFromProps != null && (f.__s == f.state && (f.__s = g({}, f.__s)), g(f.__s, M.getDerivedStateFromProps(C, f.__s))), m = f.props, v = f.state, f.__v = n, p) w && M.getDerivedStateFromProps == null && f.componentWillMount != null && f.componentWillMount(), w && f.componentDidMount != null && f.__h.push(f.componentDidMount);
		else {
			if (w && M.getDerivedStateFromProps == null && C !== m && f.componentWillReceiveProps != null && f.componentWillReceiveProps(C, E), !f.__e && f.shouldComponentUpdate != null && !1 === f.shouldComponentUpdate(C, f.__s, E) || n.__v == r.__v) {
				for (n.__v != r.__v && (f.props = C, f.state = f.__s, f.__d = !1), n.__e = r.__e, n.__k = r.__k, n.__k.some(function(e) {
					e && (e.__ = n);
				}), D = 0; D < f._sb.length; D++) f.__h.push(f._sb[D]);
				f._sb = [], f.__h.length && s.push(f);
				break e;
			}
			f.componentWillUpdate != null && f.componentWillUpdate(C, f.__s, E), w && f.componentDidUpdate != null && f.__h.push(function() {
				f.componentDidUpdate(m, v, y);
			});
		}
		if (f.context = E, f.props = C, f.__P = e, f.__e = !1, O = t.__r, te = 0, w) {
			for (f.state = f.__s, f.__d = !1, O && O(n), d = f.render(f.props, f.state, f.context), k = 0; k < f._sb.length; k++) f.__h.push(f._sb[k]);
			f._sb = [];
		} else do
			f.__d = !1, O && O(n), d = f.render(f.props, f.state, f.context), f.state = f.__s;
		while (f.__d && ++te < 25);
		f.state = f.__s, f.getChildContext != null && (i = g(g({}, i), f.getChildContext())), w && !p && f.getSnapshotBeforeUpdate != null && (y = f.getSnapshotBeforeUpdate(m, v)), A = d, d != null && d.type === b && d.key == null && (A = ie(d.props.children)), c = ee(e, h(A) ? A : [A], n, r, i, a, o, s, c, l, u), f.base = n.__e, n.__u &= -161, f.__h.length && s.push(f), S && (f.__E = f.__ = null);
	} catch (e) {
		if (n.__v = null, l || o != null) {
			if (e.then) {
				for (n.__u |= l ? 160 : 128; c && c.nodeType == 8 && c.nextSibling;) c = c.nextSibling;
				o[o.indexOf(c)] = null, n.__e = c;
			} else {
				for (j = o.length; j--;) _(o[j]);
				ne(n);
			}
		} else n.__e = r.__e, n.__k = r.__k, e.then || ne(n);
		t.__e(e, n, r);
	}
	else o == null && n.__v == r.__v ? (n.__k = r.__k, n.__e = r.__e) : c = n.__e = ae(r.__e, n, r, i, a, o, s, l, u);
	return (d = t.diffed) && d(n), 128 & n.__u ? void 0 : c;
}
function ne(e) {
	e && e.__c && (e.__c.__e = !0), e && e.__k && e.__k.forEach(ne);
}
function re(e, n, r) {
	for (var i = 0; i < r.length; i++) oe(r[i], r[++i], r[++i]);
	t.__c && t.__c(n, e), e.some(function(n) {
		try {
			e = n.__h, n.__h = [], e.some(function(e) {
				e.call(n);
			});
		} catch (e) {
			t.__e(e, n.__v);
		}
	});
}
function ie(e) {
	return typeof e != "object" || !e || e.__b && e.__b > 0 ? e : h(e) ? e.map(ie) : g({}, e);
}
function ae(n, r, i, a, o, s, c, l, u) {
	var d, p, m, g, v, y, b, x = i.props, C = r.props, w = r.type;
	if (w == "svg" ? o = "http://www.w3.org/2000/svg" : w == "math" ? o = "http://www.w3.org/1998/Math/MathML" : o ||= "http://www.w3.org/1999/xhtml", s != null) {
		for (d = 0; d < s.length; d++) if ((v = s[d]) && "setAttribute" in v == !!w && (w ? v.localName == w : v.nodeType == 3)) {
			n = v, s[d] = null;
			break;
		}
	}
	if (n == null) {
		if (w == null) return document.createTextNode(C);
		n = document.createElementNS(o, w, C.is && C), l &&= (t.__m && t.__m(r, s), !1), s = null;
	}
	if (w == null) x === C || l && n.data == C || (n.data = C);
	else {
		if (s &&= e.call(n.childNodes), x = i.props || f, !l && s != null) for (x = {}, d = 0; d < n.attributes.length; d++) x[(v = n.attributes[d]).name] = v.value;
		for (d in x) if (v = x[d], d != "children") {
			if (d == "dangerouslySetInnerHTML") m = v;
			else if (!(d in C)) {
				if (d == "value" && "defaultValue" in C || d == "checked" && "defaultChecked" in C) continue;
				A(n, d, null, v, o);
			}
		}
		for (d in C) v = C[d], d == "children" ? g = v : d == "dangerouslySetInnerHTML" ? p = v : d == "value" ? y = v : d == "checked" ? b = v : l && typeof v != "function" || x[d] === v || A(n, d, v, x[d], o);
		if (p) l || m && (p.__html == m.__html || p.__html == n.innerHTML) || (n.innerHTML = p.__html), r.__k = [];
		else if (m && (n.innerHTML = ""), ee(r.type == "template" ? n.content : n, h(g) ? g : [g], r, i, a, w == "foreignObject" ? "http://www.w3.org/1999/xhtml" : o, s, c, s ? s[0] : i.__k && S(i, 0), l, u), s != null) for (d = s.length; d--;) _(s[d]);
		l || (d = "value", w == "progress" && y == null ? n.removeAttribute("value") : y != null && (y !== n[d] || w == "progress" && !y || w == "option" && y != x[d]) && A(n, d, y, x[d], o), d = "checked", b != null && b != n[d] && A(n, d, b, x[d], o));
	}
	return n;
}
function oe(e, n, r) {
	try {
		if (typeof e == "function") {
			var i = typeof e.__u == "function";
			i && e.__u(), i && n == null || (e.__u = e(n));
		} else e.current = n;
	} catch (e) {
		t.__e(e, r);
	}
}
function se(e, n, r) {
	var i, a;
	if (t.unmount && t.unmount(e), (i = e.ref) && (i.current && i.current != e.__e || oe(i, null, n)), (i = e.__c) != null) {
		if (i.componentWillUnmount) try {
			i.componentWillUnmount();
		} catch (e) {
			t.__e(e, n);
		}
		i.base = i.__P = null;
	}
	if (i = e.__k) for (a = 0; a < i.length; a++) i[a] && se(i[a], n, r || typeof e.type != "function");
	r || _(e.__e), e.__c = e.__ = e.__e = void 0;
}
function ce(e, t, n) {
	return this.constructor(e, n);
}
function le(n, r, i) {
	var a, o, s, c;
	r == document && (r = document.documentElement), t.__ && t.__(n, r), o = (a = typeof i == "function") ? null : i && i.__k || r.__k, s = [], c = [], M(r, n = (!a && i || r).__k = v(b, null, [n]), o || f, f, r.namespaceURI, !a && i ? [i] : o ? null : r.firstChild ? e.call(r.childNodes) : null, s, !a && i ? i : o ? o.__e : r.firstChild, a, c), re(s, n, c);
}
function ue(e, t) {
	le(e, t, ue);
}
function de(e) {
	function t(e) {
		var n, r;
		return this.getChildContext || (n = /* @__PURE__ */ new Set(), (r = {})[t.__c] = this, this.getChildContext = function() {
			return r;
		}, this.componentWillUnmount = function() {
			n = null;
		}, this.shouldComponentUpdate = function(e) {
			this.props.value != e.value && n.forEach(function(e) {
				e.__e = !0, w(e);
			});
		}, this.sub = function(e) {
			n.add(e);
			var t = e.componentWillUnmount;
			e.componentWillUnmount = function() {
				n && n.delete(e), t && t.call(e);
			};
		}), e.children;
	}
	return t.__c = "__cC" + d++, t.__ = e, t.Provider = t.__l = (t.Consumer = function(e, t) {
		return e.children(t);
	}).contextType = t, t;
}
e = p.slice, t = { __e: function(e, t, n, r) {
	for (var i, a, o; t = t.__;) if ((i = t.__c) && !i.__) try {
		if ((a = i.constructor) && a.getDerivedStateFromError != null && (i.setState(a.getDerivedStateFromError(e)), o = i.__d), i.componentDidCatch != null && (i.componentDidCatch(e, r || {}), o = i.__d), o) return i.__E = i;
	} catch (t) {
		e = t;
	}
	throw e;
} }, n = 0, x.prototype.setState = function(e, t) {
	var n = this.__s != null && this.__s != this.state ? this.__s : this.__s = g({}, this.state);
	typeof e == "function" && (e = e(g({}, n), this.props)), e && g(n, e), e != null && this.__v && (t && this._sb.push(t), w(this));
}, x.prototype.forceUpdate = function(e) {
	this.__v && (this.__e = !0, e && this.__h.push(e), w(this));
}, x.prototype.render = b, r = [], a = typeof Promise == "function" ? Promise.prototype.then.bind(Promise.resolve()) : setTimeout, o = function(e, t) {
	return e.__v.__b - t.__v.__b;
}, T.__r = 0, s = /(PointerCapture)$|Capture$/i, c = 0, l = j(!1), u = j(!0), d = 0;
// cutout/node_modules/preact/hooks/dist/hooks.module.js
var N, P, fe, pe, F = 0, me = [], I = t, he = I.__b, ge = I.__r, _e = I.diffed, ve = I.__c, ye = I.unmount, be = I.__;
function L(e, t) {
	I.__h && I.__h(P, e, F || t), F = 0;
	var n = P.__H || (P.__H = {
		__: [],
		__h: []
	});
	return e >= n.__.length && n.__.push({}), n.__[e];
}
function R(e) {
	return F = 1, xe(je, e);
}
function xe(e, t, n) {
	var r = L(N++, 2);
	if (r.t = e, !r.__c && (r.__ = [n ? n(t) : je(void 0, t), function(e) {
		var t = r.__N ? r.__N[0] : r.__[0], n = r.t(t, e);
		t !== n && (r.__N = [n, r.__[1]], r.__c.setState({}));
	}], r.__c = P, !P.__f)) {
		var i = function(e, t, n) {
			if (!r.__c.__H) return !0;
			var i = r.__c.__H.__.filter(function(e) {
				return !!e.__c;
			});
			if (i.every(function(e) {
				return !e.__N;
			})) return !a || a.call(this, e, t, n);
			var o = r.__c.props !== e;
			return i.forEach(function(e) {
				if (e.__N) {
					var t = e.__[0];
					e.__ = e.__N, e.__N = void 0, t !== e.__[0] && (o = !0);
				}
			}), a && a.call(this, e, t, n) || o;
		};
		P.__f = !0;
		var a = P.shouldComponentUpdate, o = P.componentWillUpdate;
		P.componentWillUpdate = function(e, t, n) {
			if (this.__e) {
				var r = a;
				a = void 0, i(e, t, n), a = r;
			}
			o && o.call(this, e, t, n);
		}, P.shouldComponentUpdate = i;
	}
	return r.__N || r.__;
}
function z(e, t) {
	var n = L(N++, 3);
	!I.__s && Ae(n.__H, t) && (n.__ = e, n.u = t, P.__H.__h.push(n));
}
function Se(e) {
	return F = 5, Ce(function() {
		return { current: e };
	}, []);
}
function Ce(e, t) {
	var n = L(N++, 7);
	return Ae(n.__H, t) && (n.__ = e(), n.__H = t, n.__h = e), n.__;
}
function we(e, t) {
	return F = 8, Ce(function() {
		return e;
	}, t);
}
function Te(e) {
	var t = P.context[e.__c], n = L(N++, 9);
	return n.c = e, t ? (n.__ ?? (n.__ = !0, t.sub(P)), t.props.value) : e.__;
}
function Ee() {
	for (var e; e = me.shift();) if (e.__P && e.__H) try {
		e.__H.__h.forEach(B), e.__H.__h.forEach(ke), e.__H.__h = [];
	} catch (t) {
		e.__H.__h = [], I.__e(t, e.__v);
	}
}
I.__b = function(e) {
	P = null, he && he(e);
}, I.__ = function(e, t) {
	e && t.__k && t.__k.__m && (e.__m = t.__k.__m), be && be(e, t);
}, I.__r = function(e) {
	ge && ge(e), N = 0;
	var t = (P = e.__c).__H;
	t && (fe === P ? (t.__h = [], P.__h = [], t.__.forEach(function(e) {
		e.__N && (e.__ = e.__N), e.u = e.__N = void 0;
	})) : (t.__h.forEach(B), t.__h.forEach(ke), t.__h = [], N = 0)), fe = P;
}, I.diffed = function(e) {
	_e && _e(e);
	var t = e.__c;
	t && t.__H && (t.__H.__h.length && (me.push(t) !== 1 && pe === I.requestAnimationFrame || ((pe = I.requestAnimationFrame) || Oe)(Ee)), t.__H.__.forEach(function(e) {
		e.u && (e.__H = e.u), e.u = void 0;
	})), fe = P = null;
}, I.__c = function(e, t) {
	t.some(function(e) {
		try {
			e.__h.forEach(B), e.__h = e.__h.filter(function(e) {
				return !e.__ || ke(e);
			});
		} catch (n) {
			t.some(function(e) {
				e.__h &&= [];
			}), t = [], I.__e(n, e.__v);
		}
	}), ve && ve(e, t);
}, I.unmount = function(e) {
	ye && ye(e);
	var t, n = e.__c;
	n && n.__H && (n.__H.__.forEach(function(e) {
		try {
			B(e);
		} catch (e) {
			t = e;
		}
	}), n.__H = void 0, t && I.__e(t, n.__v));
};
var De = typeof requestAnimationFrame == "function";
function Oe(e) {
	var t, n = function() {
		clearTimeout(r), De && cancelAnimationFrame(t), setTimeout(e);
	}, r = setTimeout(n, 35);
	De && (t = requestAnimationFrame(n));
}
function B(e) {
	var t = P, n = e.__c;
	typeof n == "function" && (e.__c = void 0, n()), P = t;
}
function ke(e) {
	var t = P;
	e.__c = e.__(), P = t;
}
function Ae(e, t) {
	return !e || e.length !== t.length || t.some(function(t, n) {
		return t !== e[n];
	});
}
function je(e, t) {
	return typeof t == "function" ? t(e) : t;
}
// cutout/node_modules/preact/compat/dist/compat.module.js
function Me(e, t) {
	for (var n in t) e[n] = t[n];
	return e;
}
function Ne(e, t) {
	for (var n in e) if (n !== "__source" && !(n in t)) return !0;
	for (var r in t) if (r !== "__source" && e[r] !== t[r]) return !0;
	return !1;
}
function Pe(e, t) {
	this.props = e, this.context = t;
}
(Pe.prototype = new x()).isPureReactComponent = !0, Pe.prototype.shouldComponentUpdate = function(e, t) {
	return Ne(this.props, e) || Ne(this.state, t);
};
var Fe = t.__b;
t.__b = function(e) {
	e.type && e.type.__f && e.ref && (e.props.ref = e.ref, e.ref = null), Fe && Fe(e);
};
var Ie = typeof Symbol < "u" && Symbol.for && Symbol.for("react.forward_ref") || 3911;
function Le(e) {
	function t(t) {
		var n = Me({}, t);
		return delete n.ref, e(n, t.ref || null);
	}
	return t.$$typeof = Ie, t.render = e, t.prototype.isReactComponent = t.__f = !0, t.displayName = "ForwardRef(" + (e.displayName || e.name) + ")", t;
}
var Re = t.__e;
t.__e = function(e, t, n, r) {
	if (e.then) {
		for (var i, a = t; a = a.__;) if ((i = a.__c) && i.__c) return t.__e ?? (t.__e = n.__e, t.__k = n.__k), i.__c(e, t);
	}
	Re(e, t, n, r);
};
var ze = t.unmount;
function Be(e, t, n) {
	return e && (e.__c && e.__c.__H && (e.__c.__H.__.forEach(function(e) {
		typeof e.__c == "function" && e.__c();
	}), e.__c.__H = null), (e = Me({}, e)).__c != null && (e.__c.__P === n && (e.__c.__P = t), e.__c.__e = !0, e.__c = null), e.__k = e.__k && e.__k.map(function(e) {
		return Be(e, t, n);
	})), e;
}
function Ve(e, t, n) {
	return e && n && (e.__v = null, e.__k = e.__k && e.__k.map(function(e) {
		return Ve(e, t, n);
	}), e.__c && e.__c.__P === t && (e.__e && n.appendChild(e.__e), e.__c.__e = !0, e.__c.__P = n)), e;
}
function He() {
	this.__u = 0, this.o = null, this.__b = null;
}
function Ue(e) {
	var t = e.__.__c;
	return t && t.__a && t.__a(e);
}
function V() {
	this.i = null, this.l = null;
}
t.unmount = function(e) {
	var t = e.__c;
	t && t.__R && t.__R(), t && 32 & e.__u && (e.type = null), ze && ze(e);
}, (He.prototype = new x()).__c = function(e, t) {
	var n = t.__c, r = this;
	r.o ??= [], r.o.push(n);
	var i = Ue(r.__v), a = !1, o = function() {
		a || (a = !0, n.__R = null, i ? i(s) : s());
	};
	n.__R = o;
	var s = function() {
		if (!--r.__u) {
			if (r.state.__a) {
				var e = r.state.__a;
				r.__v.__k[0] = Ve(e, e.__c.__P, e.__c.__O);
			}
			var t;
			for (r.setState({ __a: r.__b = null }); t = r.o.pop();) t.forceUpdate();
		}
	};
	r.__u++ || 32 & t.__u || r.setState({ __a: r.__b = r.__v.__k[0] }), e.then(o, o);
}, He.prototype.componentWillUnmount = function() {
	this.o = [];
}, He.prototype.render = function(e, t) {
	if (this.__b) {
		if (this.__v.__k) {
			var n = document.createElement("div"), r = this.__v.__k[0].__c;
			this.__v.__k[0] = Be(this.__b, n, r.__O = r.__P);
		}
		this.__b = null;
	}
	var i = t.__a && v(b, null, e.fallback);
	return i && (i.__u &= -33), [v(b, null, t.__a ? null : e.children), i];
};
var We = function(e, t, n) {
	if (++n[1] === n[0] && e.l.delete(t), e.props.revealOrder && (e.props.revealOrder[0] !== "t" || !e.l.size)) for (n = e.i; n;) {
		for (; n.length > 3;) n.pop()();
		if (n[1] < n[0]) break;
		e.i = n = n[2];
	}
};
(V.prototype = new x()).__a = function(e) {
	var t = this, n = Ue(t.__v), r = t.l.get(e);
	return r[0]++, function(i) {
		var a = function() {
			t.props.revealOrder ? (r.push(i), We(t, e, r)) : i();
		};
		n ? n(a) : a();
	};
}, V.prototype.render = function(e) {
	this.i = null, this.l = /* @__PURE__ */ new Map();
	var t = O(e.children);
	e.revealOrder && e.revealOrder[0] === "b" && t.reverse();
	for (var n = t.length; n--;) this.l.set(t[n], this.i = [
		1,
		0,
		this.i
	]);
	return e.children;
}, V.prototype.componentDidUpdate = V.prototype.componentDidMount = function() {
	var e = this;
	this.l.forEach(function(t, n) {
		We(e, n, t);
	});
};
var Ge = typeof Symbol < "u" && Symbol.for && Symbol.for("react.element") || 60103, Ke = /^(?:accent|alignment|arabic|baseline|cap|clip(?!PathU)|color|dominant|fill|flood|font|glyph(?!R)|horiz|image(!S)|letter|lighting|marker(?!H|W|U)|overline|paint|pointer|shape|stop|strikethrough|stroke|text(?!L)|transform|underline|unicode|units|v|vector|vert|word|writing|x(?!C))[A-Z]/, qe = /^on(Ani|Tra|Tou|BeforeInp|Compo)/, Je = /[A-Z0-9]/g, Ye = typeof document < "u", Xe = function(e) {
	return (typeof Symbol < "u" && typeof Symbol() == "symbol" ? /fil|che|rad/ : /fil|che|ra/).test(e);
};
x.prototype.isReactComponent = {}, [
	"componentWillMount",
	"componentWillReceiveProps",
	"componentWillUpdate"
].forEach(function(e) {
	Object.defineProperty(x.prototype, e, {
		configurable: !0,
		get: function() {
			return this["UNSAFE_" + e];
		},
		set: function(t) {
			Object.defineProperty(this, e, {
				configurable: !0,
				writable: !0,
				value: t
			});
		}
	});
});
var Ze = t.event;
function Qe() {}
function $e() {
	return this.cancelBubble;
}
function et() {
	return this.defaultPrevented;
}
t.event = function(e) {
	return Ze && (e = Ze(e)), e.persist = Qe, e.isPropagationStopped = $e, e.isDefaultPrevented = et, e.nativeEvent = e;
};
var tt = {
	enumerable: !1,
	configurable: !0,
	get: function() {
		return this.class;
	}
}, nt = t.vnode;
t.vnode = function(e) {
	typeof e.type == "string" && function(e) {
		var t = e.props, n = e.type, r = {}, i = n.indexOf("-") === -1;
		for (var a in t) {
			var o = t[a];
			if (!(a === "value" && "defaultValue" in t && o == null || Ye && a === "children" && n === "noscript" || a === "class" || a === "className")) {
				var s = a.toLowerCase();
				a === "defaultValue" && "value" in t && t.value == null ? a = "value" : a === "download" && !0 === o ? o = "" : s === "translate" && o === "no" ? o = !1 : s[0] === "o" && s[1] === "n" ? s === "ondoubleclick" ? a = "ondblclick" : s !== "onchange" || n !== "input" && n !== "textarea" || Xe(t.type) ? s === "onfocus" ? a = "onfocusin" : s === "onblur" ? a = "onfocusout" : qe.test(a) && (a = s) : s = a = "oninput" : i && Ke.test(a) ? a = a.replace(Je, "-$&").toLowerCase() : o === null && (o = void 0), s === "oninput" && r[a = s] && (a = "oninputCapture"), r[a] = o;
			}
		}
		n == "select" && r.multiple && Array.isArray(r.value) && (r.value = O(t.children).forEach(function(e) {
			e.props.selected = r.value.indexOf(e.props.value) != -1;
		})), n == "select" && r.defaultValue != null && (r.value = O(t.children).forEach(function(e) {
			e.props.selected = r.multiple ? r.defaultValue.indexOf(e.props.value) != -1 : r.defaultValue == e.props.value;
		})), t.class && !t.className ? (r.class = t.class, Object.defineProperty(r, "className", tt)) : (t.className && !t.class || t.class && t.className) && (r.class = r.className = t.className), e.props = r;
	}(e), e.$$typeof = Ge, nt && nt(e);
};
var rt = t.__r;
t.__r = function(e) {
	rt && rt(e), e.__c;
};
var it = t.diffed;
t.diffed = function(e) {
	it && it(e);
	var t = e.props, n = e.__e;
	n != null && e.type === "textarea" && "value" in t && t.value !== n.value && (n.value = t.value == null ? "" : t.value);
};
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/node_modules/lucide-react/dist/esm/shared/src/utils/toKebabCase.mjs
var at = (e) => (e.match(/\d+[xX]\d+|[A-Z]?[a-z]+|[A-Z]|\d+/g) ?? []).join("-").toLowerCase();
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/node_modules/lucide-react/dist/esm/shared/src/utils/toLucideIconData.mjs
function ot(e, t, n = []) {
	if (t == null) throw Error("[lucide]: iconNode is required when icon name is used");
	return {
		name: at(e),
		size: 24,
		node: t,
		...n.length > 0 ? { aliases: n } : {}
	};
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/node_modules/lucide-react/dist/esm/shared/src/utils/toCamelCase.mjs
var st = (e) => {
	let t = "", n = !1;
	for (let r of e) r === "-" || r === "_" || r <= " " ? n = t.length > 0 : (t.length === 0 ? t += r.toLowerCase() : t += n ? r.toUpperCase() : r, n = !1);
	return t;
}, ct = (e) => {
	let t = st(e);
	return t.charAt(0).toUpperCase() + t.slice(1);
}, lt = (...e) => {
	let t = /* @__PURE__ */ new Set();
	for (let n of e) if (typeof n == "string") for (let e of n.split(/\s+/)) e && t.add(e);
	return [...t].join(" ");
}, H = {
	xmlns: "http://www.w3.org/2000/svg",
	width: 24,
	height: 24,
	viewBox: "0 0 24 24",
	fill: "none",
	stroke: "currentColor",
	"stroke-width": 2,
	"stroke-linecap": "round",
	"stroke-linejoin": "round"
};
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/node_modules/lucide-react/dist/esm/shared/src/build/buildLucideIconNode.mjs
function U(e) {
	return e != null;
}
function ut(e, t = {}) {
	let n = t.attributeNames ?? {}, r = (e) => n[e] ?? e, i = e.size ?? e.width ?? H.width, a = e.size ?? e.height ?? H.height, o = e.aliases?.filter((e) => typeof e == "string" && e.trim() !== "").map((e) => `lucide-${e}`) ?? [], s = [...e.name ? [`lucide-${e.name}`] : [], ...o], c = t.className?.split(" ").filter(Boolean) ?? [], l = t.includeDefaultClasses === !1 ? lt(...c) : lt("lucide", ...s, ...c), u = t.strokeWidth ?? H["stroke-width"];
	if (t.absoluteStrokeWidth) {
		let n = Number(u) * Number(e.size ?? e.width ?? H.width) / Number(t.size ?? t.width ?? H.width);
		Number.isFinite(n) && (u = n);
	}
	return [
		"svg",
		{
			...Object.entries(H).reduce((e, [t, n]) => (e[r(t)] = n, e), {}),
			..."color" in t && t.color && { [r("stroke")]: t.color },
			..."size" in t && U(t.size) && {
				[r("width")]: t.size,
				[r("height")]: t.size
			},
			..."width" in t && U(t.width) && { [r("width")]: t.width },
			..."height" in t && U(t.height) && { [r("height")]: t.height },
			[r("stroke-width")]: u,
			...l && { [r("class")]: l },
			[r("viewBox")]: `0 0 ${i} ${a}`,
			...t.hasA11yProp === !1 ? { [r("aria-hidden")]: "true" } : {},
			..."attributes" in t && t.attributes
		},
		e.node.map((e) => {
			let [n, i, a] = e, o = t.nonScalingStroke ? {
				[r("vector-effect")]: "non-scaling-stroke",
				...i
			} : i;
			return a ? [
				n,
				o,
				a
			] : [n, o];
		})
	];
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/node_modules/lucide-react/dist/esm/shared/src/build/buildLucideIconForReact.mjs
function dt(e, t = {}) {
	return ut(e, {
		...t,
		attributeNames: {
			...t.attributeNames,
			class: "className",
			"stroke-width": "strokeWidth",
			"stroke-linecap": "strokeLinecap",
			"stroke-linejoin": "strokeLinejoin",
			"vector-effect": "vectorEffect"
		}
	});
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/node_modules/lucide-react/dist/esm/shared/src/utils/hasA11yProp.mjs
var ft = (e) => {
	if (typeof e != "object" || !e) return !1;
	for (let t in e) if (Object.prototype.hasOwnProperty.call(e, t) && (t.startsWith("aria-") || t === "role" || t === "title") && e[t] != null) return !0;
	return !1;
}, pt = de({}), mt = () => Te(pt), ht = Le(({ color: e, size: t, width: n, height: r, strokeWidth: i, absoluteStrokeWidth: a, nonScalingStroke: o, className: s = "", children: c, iconNode: l = [], icon: u = {
	node: l,
	aliases: [],
	size: 24
}, ...d }, f) => {
	let { size: p = 24, strokeWidth: m = 2, absoluteStrokeWidth: h = !1, nonScalingStroke: g = !1, color: _ = "currentColor", className: y = "" } = mt() ?? {}, b = ft(d), [x, S, C = []] = dt(u, {
		color: e ?? _,
		width: n ?? t ?? p,
		height: r ?? t ?? p,
		strokeWidth: i ?? m,
		absoluteStrokeWidth: a ?? h,
		nonScalingStroke: o ?? g,
		className: lt(y, s),
		hasA11yProp: b,
		attributes: d
	});
	return v(x, {
		ref: f,
		...S
	}, [...C.map(([e, t]) => v(e, t)), ...Array.isArray(c) ? c : [c]]);
});
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/node_modules/lucide-react/dist/esm/createLucideIcon.mjs
function W(e, t = [], n = []) {
	let r = typeof e == "string" ? ot(e, t, n) : e, i = Le(({ className: e, ...t }, n) => v(ht, {
		ref: n,
		icon: r,
		className: e,
		...t
	}));
	return r.name && (i.displayName = ct(r.name)), i;
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/node_modules/lucide-react/dist/esm/icons/chevrons-left-right.mjs
var gt = {
	name: "chevrons-left-right",
	size: 24,
	node: [["path", {
		d: "m9 7-5 5 5 5",
		key: "j5w590"
	}], ["path", {
		d: "m15 7 5 5-5 5",
		key: "1bl6da"
	}]]
};
gt.node;
var _t = W(gt), vt = {
	name: "download",
	size: 24,
	node: [
		["path", {
			d: "M12 15V3",
			key: "m9g1x1"
		}],
		["path", {
			d: "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4",
			key: "ih7n3h"
		}],
		["path", {
			d: "m7 10 5 5 5-5",
			key: "brsn70"
		}]
	]
};
vt.node;
var yt = W(vt), bt = {
	name: "loader-circle",
	size: 24,
	node: [["path", {
		d: "M21 12a9 9 0 1 1-6.219-8.56",
		key: "13zald"
	}]],
	aliases: ["loader-2"]
};
bt.node;
var xt = W(bt), St = {
	name: "scissors",
	size: 24,
	node: [
		["circle", {
			cx: "6",
			cy: "6",
			r: "3",
			key: "1lh9wr"
		}],
		["path", {
			d: "M8.12 8.12 12 12",
			key: "1alkpv"
		}],
		["path", {
			d: "M20 4 8.12 15.88",
			key: "xgtan2"
		}],
		["circle", {
			cx: "6",
			cy: "18",
			r: "3",
			key: "fqmcym"
		}],
		["path", {
			d: "M14.8 14.8 20 20",
			key: "ptml3r"
		}]
	]
};
St.node;
var Ct = W(St), wt = {
	name: "upload",
	size: 24,
	node: [
		["path", {
			d: "M12 3v12",
			key: "1x0j5s"
		}],
		["path", {
			d: "m17 8-5-5-5 5",
			key: "7q97r8"
		}],
		["path", {
			d: "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4",
			key: "ih7n3h"
		}]
	]
};
wt.node;
var Tt = W(wt), Et = {
	name: "x",
	size: 24,
	node: [["path", {
		d: "M18 6 6 18",
		key: "1bl5f8"
	}], ["path", {
		d: "m6 6 12 12",
		key: "d8bk6v"
	}]]
};
Et.node;
var Dt = W(Et), G = {
	account: Vt("account"),
	buy: Ht("buy"),
	removeBackground: Ht("removeBackground")
}, K = class extends Error {
	status;
	field;
	requestId;
	constructor(e, t, n, r) {
		super(t), this.name = "BladeError", this.status = e, this.field = n, this.requestId = r;
	}
}, Ot = (e) => typeof e == "object" && !!e && "job" in e && "state" in e, kt = /* @__PURE__ */ new Set(), At = /* @__PURE__ */ new Set(), q, jt = null, Mt = null, Nt = !1, Pt = 0, J = () => kt.forEach((e) => e()), Y = (e) => {
	q = e, jt = null, At.forEach((e) => e());
};
function Ft(e) {
	let t = e.headers.get("X-Blade-Version");
	t && (Mt === null ? Mt = t : Mt !== t && (Nt = !0));
}
async function It(e) {
	if (e.ok) return;
	let t = await e.text(), n = `Request failed (${e.status})`, r;
	try {
		let e = JSON.parse(t);
		typeof e.error == "string" && (n = e.error), typeof e.field == "string" && (r = e.field);
	} catch {
		t && (n = t);
	}
	throw new K(e.status, n, r, e.headers.get("Request-Id") ?? void 0);
}
async function X(e) {
	Ft(e), await It(e);
	let t = await e.text();
	return t ? JSON.parse(t) : void 0;
}
var Lt = () => typeof crypto < "u" && typeof crypto.randomUUID == "function" ? crypto.randomUUID() : `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`;
async function Rt(e) {
	return (await X(await cutoutFetch("/api/blade/files", {
		method: "POST",
		credentials: "same-origin",
		headers: {
			"Content-Type": e.type || "application/octet-stream",
			"X-Filename": encodeURIComponent(e.name)
		},
		body: e
	}))).id;
}
async function zt(e) {
	if (typeof File < "u" && e instanceof File) return Rt(e);
	if (Array.isArray(e)) return Promise.all(e.map(zt));
	if (e && typeof e == "object") {
		let t = Object.getPrototypeOf(e);
		if (t === Object.prototype || t === null) return Object.fromEntries(await Promise.all(Object.entries(e).map(async ([e, t]) => [e, await zt(t)])));
	}
	return e;
}
function Bt(e, t, n) {
	let r = t && typeof t == "object" ? { ...t } : {}, i = e.replace(/\{([a-zA-Z_][a-zA-Z0-9_]*)\}/g, (e, t) => {
		let n = r[t];
		return delete r[t], encodeURIComponent(String(n ?? ""));
	});
	if (!n) return {
		url: i,
		bodyArgs: r
	};
	let a = new URLSearchParams();
	for (let [e, t] of Object.entries(r)) t != null && (Array.isArray(t) ? t.forEach((t) => a.append(e, String(t))) : a.set(e, String(t)));
	let o = a.toString();
	return {
		url: o ? `${i}?${o}` : i,
		bodyArgs: {}
	};
}
function Vt(e, t) {
	return (async (n) => {
		let { url: r } = Bt(t ?? `/api/${e}`, n, !0);
		return X(await cutoutFetch(r, { credentials: "same-origin" }));
	});
}
function Ht(e, t = "POST", n) {
	return (async (r, i) => {
		let { url: a, bodyArgs: o } = Bt(n ?? `/api/${e}`, r, !1), s = JSON.stringify(r === void 0 ? {} : await zt(o)), c = await X(await cutoutFetch(a, {
			method: t,
			credentials: "same-origin",
			headers: {
				"Content-Type": "application/json",
				"Idempotency-Key": i?.idempotencyKey ?? Lt()
			},
			body: s
		}));
		return J(), c;
	});
}
var Z = async (e, t = {}) => X(await cutoutFetch(`/api/blade/${e}`, {
	method: "POST",
	credentials: "same-origin",
	headers: { "Content-Type": "application/json" },
	body: JSON.stringify(t)
})), Ut = async () => {
	let e = await X(await cutoutFetch("/api/blade/me", { credentials: "same-origin" }));
	return Y(e.user), e.user;
}, Wt = {
	signup: async (e) => {
		let t = await Z("signup", e);
		return Y(t), J(), t;
	},
	login: async (e) => {
		let t = await Z("login", e);
		return Y(t), J(), t;
	},
	logout: async () => {
		await Z("logout"), Y(null), J();
	},
	updateName: async (e) => {
		let t = await Z("account/name", { name: e });
		return Y(t), t;
	},
	changePassword: (e) => Z("account/password", e),
	deleteAccount: async (e) => {
		await Z("account/delete", { password: e }), Y(null), J();
	}
};
function Gt(e, t) {
	let n = !e || arguments.length > 1 && t === null, r = n ? null : JSON.stringify(t ?? null), [i, a] = R(0), [o, s] = R({
		data: void 0,
		error: null,
		loading: !n
	});
	return z(() => {
		let e = () => a((e) => e + 1), t = () => {
			document.visibilityState === "visible" && e();
		};
		return kt.add(e), window.addEventListener("focus", e), document.addEventListener("visibilitychange", t), () => {
			kt.delete(e), window.removeEventListener("focus", e), document.removeEventListener("visibilitychange", t);
		};
	}, []), z(() => {
		if (n) return s({
			data: void 0,
			error: null,
			loading: !1
		});
		let r = !0;
		return s((e) => ({
			...e,
			loading: e.data === void 0
		})), e(t ?? void 0).then((e) => r && s({
			data: e,
			error: null,
			loading: !1
		}), (e) => r && s((t) => ({
			data: t.data,
			error: e instanceof K ? e : new K(0, String(e)),
			loading: !1
		}))), () => {
			r = !1;
		};
	}, [
		e,
		r,
		n,
		i
	]), {
		...o,
		reload: () => a((e) => e + 1)
	};
}
function Kt() {
	let [e, t] = R(q ?? null), [n, r] = R(q === void 0);
	return z(() => {
		let e = () => {
			t(q ?? null), r(!1);
		};
		return At.add(e), q === void 0 ? jt ??= Ut().catch(() => (Y(null), null)) : e(), () => {
			At.delete(e);
		};
	}, []), {
		user: e,
		loading: n,
		reload: () => {
			Ut();
		}
	};
}
function qt(e) {
	let t = {
		job: null,
		steps: [],
		shown: "",
		connected: !1,
		error: null
	}, [n, r] = R(t);
	z(() => {
		if (r(t), e === null) return;
		let n = !0, i = null, a = null, o = 1e3, s = !1, c = () => {
			n && !s && (i = new CutoutEvents(`/api/blade/jobs/${e}/events`, { withCredentials: !0 }), i.onopen = () => {
				o = 1e3, n && r((e) => ({
					...e,
					connected: !0
				}));
			}, i.addEventListener("step", (e) => {
				let t = JSON.parse(e.data);
				n && r((e) => ({
					...e,
					steps: [...e.steps.filter((e) => e.index !== t.index), t].sort((e, t) => e.index - t.index)
				}));
			}), i.addEventListener("show", (e) => n && r((t) => ({
				...t,
				shown: t.shown + e.data
			}))), i.addEventListener("retry", () => n && r((e) => ({
				...e,
				shown: ""
			}))), i.addEventListener("state", (t) => {
				let a = JSON.parse(t.data);
				(a.state === "done" || a.state === "failed") && (s = !0, i?.close()), n && r((t) => ({
					...t,
					connected: !s,
					job: {
						id: e,
						state: a.state ?? t.job?.state ?? "working",
						steps: t.steps,
						result: "result" in a ? a.result : t.job?.result,
						error: "error" in a ? a.error : a.state === "failed" || a.state === "stuck" ? t.job?.error : void 0,
						question: "question" in a ? a.question : a.state === "asking" ? t.job?.question : void 0
					}
				}));
			}), i.onerror = () => {
				i?.close(), n && !s && (r((e) => ({
					...e,
					connected: !1
				})), a = setTimeout(c, o), o = Math.min(o * 2, 3e4));
			});
		};
		return cutoutFetch(`/api/blade/jobs/${e}`, { credentials: "same-origin" }).then((e) => X(e)).then((e) => {
			n && (s = e.state === "done" || e.state === "failed", r((t) => ({
				...t,
				job: e,
				steps: e.steps,
				error: null
			})), s || c());
		}, (e) => n && r((t) => ({
			...t,
			error: e instanceof K ? e : new K(0, String(e))
		}))), () => {
			n = !1, i?.close(), a && clearTimeout(a);
		};
	}, [e]);
	let i = we(async (t, n) => {
		if (e === null) throw new K(400, "No job selected");
		await X(await cutoutFetch(`/api/blade/jobs/${e}`, {
			method: "POST",
			credentials: "same-origin",
			headers: {
				"Content-Type": "application/json",
				"Idempotency-Key": n?.idempotencyKey ?? Lt()
			},
			body: JSON.stringify({ say: t })
		}));
	}, [e]);
	return {
		...n,
		say: i
	};
}
function Jt(e, t) {
	if (typeof window > "u" || Pt >= 10) return;
	Pt++;
	let n = "Unknown error";
	if (e instanceof Error) n = e.message;
	else if (typeof e == "string") n = e;
	else try {
		n = JSON.stringify(e) ?? String(e);
	} catch {
		n = String(e);
	}
	let r = e instanceof Error ? e : Error(n);
	cutoutFetch("/api/blade/errors", {
		method: "POST",
		credentials: "same-origin",
		headers: { "Content-Type": "application/json" },
		body: JSON.stringify({
			message: r.message,
			stack: r.stack,
			info: t,
			url: window.location.pathname
		}),
		keepalive: !0
	}).catch(() => {});
}
typeof window < "u" && (window.addEventListener("error", (e) => Jt(e.error ?? e.message)), window.addEventListener("unhandledrejection", (e) => Jt(e.reason)), document.addEventListener("click", (e) => {
	if (!Nt || e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
	let t = e.target instanceof Element ? e.target.closest("a[href]") : null;
	t instanceof HTMLAnchorElement && t.origin === window.location.origin && (e.preventDefault(), t.href === window.location.href ? window.location.reload() : window.location.assign(t.href));
}, !0));
var Q = (document.documentElement.lang.startsWith("zh") ? "zh-CN" : "en") == "zh-CN" ? {
	left: (e) => `还能抠 ${e} 张`,
	buy: (e, t) => `${t} 买 ${e} 张`,
	upload: "传你的照片",
	busy: "你的网络这一小时来的新访客太多了，等会儿再传。这三张照片照样能拖、能下载。",
	off: "抠图服务器现在没开。这三张照片照样能拖、能下载。",
	try: "或者试一张",
	dog: "一只狗",
	boots: "旧靴子",
	chair: "一把椅子",
	before: "原图",
	after: "抠好的",
	compare: "拖动对比",
	download: "下载 PNG",
	working: "正在去掉背景…",
	away: "服务器断了。恢复后会接着处理你的照片。",
	unreadable: "浏览器打不开这个文件，它可能不是照片。",
	signUp: "先注册一个账号",
	signUpWhy: "你的照片和买的张数都跟着账号走。",
	name: "名字",
	email: "邮箱",
	password: "密码，至少 10 位",
	create: "注册",
	noStripe: "这里没有接通收款，所以买不了，也没有扣钱。",
	failed: "没成功，再试一次。"
} : {
	left: (e) => e === 1 ? "1 photo left" : `${e} photos left`,
	buy: (e, t) => `Buy ${e} for ${t}`,
	upload: "Upload yours",
	busy: "Too many new visitors from your network this hour. The three photos here still work.",
	off: "The photo server is off right now. The three photos here still work.",
	try: "Or try one",
	dog: "A dog",
	boots: "Old boots",
	chair: "A chair",
	before: "Before",
	after: "After",
	compare: "Drag to compare",
	download: "Download PNG",
	working: "Removing the background…",
	away: "The server is away. Your photo goes on as soon as it is back.",
	unreadable: "Your browser cannot open this file as a photo.",
	signUp: "Create an account first",
	signUpWhy: "Your photos and what you buy stay with it.",
	name: "Name",
	email: "Email",
	password: "Password, at least 10 characters",
	create: "Create account",
	noStripe: "Payments are not connected here, so you cannot buy anything. No money was taken.",
	failed: "That did not work. Try again."
}, Yt = 0;
Array.isArray;
function $(e, n, r, i, a, o) {
	n ||= {};
	var s, c, l = n;
	if ("ref" in l) for (c in l = {}, n) c == "ref" ? s = n[c] : l[c] = n[c];
	var u = {
		type: e,
		props: l,
		key: r,
		ref: s,
		__k: null,
		__: null,
		__b: 0,
		__e: null,
		__c: null,
		constructor: void 0,
		__v: --Yt,
		__i: -1,
		__u: 0,
		__source: a,
		__self: o
	};
	if (typeof e == "function" && (s = e.defaultProps)) for (c in s) l[c] === void 0 && (l[c] = s[c]);
	return t.vnode && t.vnode(u), u;
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/src/components/compare.tsx
function Xt({ before: e, after: t }) {
	let [n, r] = R(null), [i, a] = R(!1), [o, s] = R(!0), c = Se(null), l = n ?? 50, u = o ? "object-cover" : "object-contain", d = (e) => {
		e?.naturalHeight && s(e.naturalWidth / e.naturalHeight >= 1.35);
	};
	z(() => d(c.current), [e]);
	let f = Se(null);
	function p(e) {
		let t = e.currentTarget.getBoundingClientRect();
		r(Math.min(100, Math.max(0, (e.clientX - t.left) / t.width * 100)));
	}
	return /* @__PURE__ */ $("div", {
		className: "compare group relative aspect-3/2 cursor-ew-resize touch-pan-y overflow-hidden rounded-md select-none has-focus-visible:ring-2 has-focus-visible:ring-ring sm:aspect-16/9",
		"data-still": n === null || void 0,
		style: { "--at": `${l}%` },
		onPointerDown: (e) => {
			e.button === 0 && (e.currentTarget.setPointerCapture(e.pointerId), a(!0), f.current = e.pointerType === "mouse" ? null : e.clientX, e.pointerType === "mouse" && p(e));
		},
		onPointerMove: (e) => {
			e.currentTarget.hasPointerCapture(e.pointerId) && (f.current !== null && Math.abs(e.clientX - f.current) < 8 || (f.current = null, p(e)));
		},
		onPointerUp: () => a(!1),
		onPointerCancel: () => a(!1),
		children: [
			/* @__PURE__ */ $("div", {
				className: "checker absolute inset-0 [clip-path:inset(0_0_0_var(--at))]",
				children: /* @__PURE__ */ $("img", {
					src: t,
					alt: Q.after,
					draggable: !1,
					className: `h-full w-full ${u}`
				})
			}),
			/* @__PURE__ */ $("div", {
				className: "absolute inset-0 bg-muted [clip-path:inset(0_calc(100%-var(--at))_0_0)]",
				children: /* @__PURE__ */ $("img", {
					ref: c,
					src: e,
					alt: Q.before,
					draggable: !1,
					onLoad: (e) => d(e.currentTarget),
					className: `h-full w-full ${u}`
				})
			}),
			/* @__PURE__ */ $("span", {
				className: "absolute bottom-3 left-3 rounded-sm bg-foreground px-2 py-1 text-xs font-medium text-background",
				children: Q.before
			}),
			/* @__PURE__ */ $("span", {
				className: "absolute right-3 bottom-3 rounded-sm bg-foreground px-2 py-1 text-xs font-medium text-background",
				children: Q.after
			}),
			/* @__PURE__ */ $("div", {
				className: "absolute inset-y-0 left-(--at) w-0.5 -translate-x-1/2 bg-white shadow-[0_0_0_1px_rgb(0_0_0/0.25)]",
				children: /* @__PURE__ */ $("span", {
					className: `absolute top-1/2 left-1/2 grid h-11 w-11 -translate-1/2 place-items-center rounded-md bg-white text-black shadow-md transition-transform duration-150 ${i ? "scale-95" : "group-hover:scale-105"}`,
					children: /* @__PURE__ */ $(_t, {
						className: "h-5 w-5",
						strokeWidth: 2,
						"aria-hidden": "true"
					})
				})
			}),
			/* @__PURE__ */ $("input", {
				type: "range",
				min: 0,
				max: 100,
				value: Math.round(l),
				onChange: (e) => r(Number(e.target.value)),
				"aria-label": Q.compare,
				className: "pointer-events-none absolute inset-0 h-full w-full opacity-0"
			})
		]
	});
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/src/lib/utils.ts
function Zt(...e) {
	return e.filter(Boolean).join(" ");
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/src/components/ui/label.tsx
function Qt({ className: e, ...t }) {
	return /* @__PURE__ */ $("label", {
		className: Zt("block text-xs font-medium text-foreground select-none", e),
		...t
	});
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/src/components/field.tsx
function $t({ id: e, label: t, hint: n, error: r, children: i }) {
	return /* @__PURE__ */ $("div", {
		className: "space-y-1.5",
		children: [
			/* @__PURE__ */ $("div", {
				className: "flex items-baseline justify-between gap-2",
				children: [/* @__PURE__ */ $(Qt, {
					htmlFor: e,
					children: t
				}), n && !r && /* @__PURE__ */ $("span", {
					className: "text-xs text-muted-foreground",
					children: n
				})]
			}),
			i,
			r && /* @__PURE__ */ $("p", {
				id: `${e}-error`,
				role: "alert",
				className: "text-xs text-destructive",
				children: r
			})
		]
	});
}
function en({ message: e }) {
	return e ? /* @__PURE__ */ $("div", {
		role: "alert",
		className: "rounded-md border border-destructive/40 bg-destructive/5 px-3 py-2 text-xs text-destructive",
		children: e
	}) : null;
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/src/components/ui/button.tsx
var tn = {
	default: "bg-primary text-primary-foreground hover:opacity-90",
	secondary: "bg-secondary text-secondary-foreground hover:bg-secondary/80",
	outline: "border border-input bg-background text-foreground hover:bg-accent hover:text-accent-foreground",
	ghost: "text-muted-foreground hover:bg-accent hover:text-foreground",
	destructive: "bg-destructive text-destructive-foreground hover:opacity-90"
}, nn = {
	default: "h-9 px-3.5 text-sm",
	sm: "h-8 px-3 text-xs",
	icon: "h-8 w-8 p-0"
};
function rn({ className: e, variant: t = "default", size: n = "default", type: r = "button", ...i }) {
	return /* @__PURE__ */ $("button", {
		type: r,
		className: Zt("inline-flex shrink-0 cursor-pointer items-center justify-center gap-1.5 rounded-md font-medium whitespace-nowrap transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50", tn[t], nn[n], e),
		...i
	});
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/src/components/ui/dialog.tsx
function an({ open: e, onClose: t, title: n, description: r, children: i }) {
	let a = Se(null);
	return z(() => {
		let t = a.current;
		t && (e && !t.open ? t.showModal() : !e && t.open && t.close());
	}, [e]), /* @__PURE__ */ $("dialog", {
		ref: a,
		onClose: t,
		onClick: (e) => {
			e.target === a.current && t();
		},
		className: "m-auto w-[calc(100%-2rem)] max-w-md rounded-md border border-border bg-card p-0 text-card-foreground shadow-lg",
		children: [/* @__PURE__ */ $("div", {
			className: "flex items-start justify-between gap-4 border-b border-border px-5 py-4",
			children: [/* @__PURE__ */ $("div", {
				className: "space-y-1",
				children: [/* @__PURE__ */ $("h2", {
					className: "text-sm font-semibold tracking-tight",
					children: n
				}), r && /* @__PURE__ */ $("p", {
					className: "text-xs text-muted-foreground",
					children: r
				})]
			}), /* @__PURE__ */ $(rn, {
				variant: "ghost",
				size: "icon",
				onClick: t,
				"aria-label": "Close dialog",
				children: /* @__PURE__ */ $(Dt, {
					className: "h-4 w-4 shrink-0",
					strokeWidth: 1.75
				})
			})]
		}), /* @__PURE__ */ $("div", {
			className: "p-5",
			children: i
		})]
	});
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/src/components/ui/input.tsx
function on({ className: e, ...t }) {
	return /* @__PURE__ */ $("input", {
		className: Zt("flex h-9 w-full rounded-md border border-input bg-background px-3 py-1.5 text-sm text-foreground placeholder:text-muted-foreground transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:cursor-not-allowed disabled:opacity-50 aria-[invalid=true]:border-destructive aria-[invalid=true]:focus-visible:ring-destructive", e),
		...t
	});
}
// ../../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/photo/web/src/app.tsx
var sn = [
	"dog",
	"boots",
	"chair"
];
async function cn(e) {
	let t = await createImageBitmap(e).catch(() => {
		throw Error(Q.unreadable);
	}), n = Math.min(1, 1440 / Math.max(t.width, t.height)), r = document.createElement("canvas");
	r.width = Math.round(t.width * n), r.height = Math.round(t.height * n), r.getContext("2d").drawImage(t, 0, 0, r.width, r.height);
	let i = await new Promise((e) => r.toBlob(e, "image/jpeg", .9));
	return new File([i], "photo.jpg", { type: "image/jpeg" });
}
function ln({ recorded: e }) {
	let [t, n] = R(!e), r = Gt(t ? G.account : null), [i, a] = R(null), [o, s] = R(null), [c, l] = R(null), [u, d] = R(!1), f = r.data ?? e, p = r.data?.photos ?? [], m = e?.photos ?? [], h = [...m, ...p].find((e) => e.id === c) ?? p[0] ?? m[0], g = i !== null || p.some((e) => !e.cutout), { reload: _ } = r;
	z(() => {
		if (!g) return;
		let e = setInterval(_, 700);
		return () => clearInterval(e);
	}, [g]);
	async function v() {
		if (s(null), t) return !0;
		try {
			return await G.account(), n(!0), !0;
		} catch (e) {
			return s(e instanceof K && e.status === 429 ? Q.busy : Q.off), !1;
		}
	}
	async function y(e) {
		let t = URL.createObjectURL(e);
		a(t);
		try {
			if (!await v()) return;
			l(null), await G.removeBackground({ photo: await cn(e) });
		} catch (e) {
			e instanceof TypeError || s(e instanceof Error ? e.message : Q.failed);
		} finally {
			a(null), URL.revokeObjectURL(t);
		}
	}
	let x = f?.left ?? 0, S = `$${(f?.packCents ?? 0) / 100}`;
	return /* @__PURE__ */ $("div", {
		className: "mx-auto flex max-w-4xl flex-col text-foreground",
		children: [
			/* @__PURE__ */ $("header", {
				className: "flex h-12 items-center gap-3 bg-background px-4",
				children: [
					/* @__PURE__ */ $(Ct, {
						className: "h-4 w-4 shrink-0",
						strokeWidth: 2,
						"aria-hidden": "true"
					}),
					/* @__PURE__ */ $(e ? "p" : "h1", {
						className: "text-sm font-semibold tracking-tight",
						children: "Cutout"
					}),
					f && /* @__PURE__ */ $(b, { children: [/* @__PURE__ */ $("span", {
						className: "ml-auto text-sm tabular-nums text-muted-foreground",
						children: Q.left(x)
					}), /* @__PURE__ */ $(rn, {
						variant: x ? "outline" : "default",
						size: "sm",
						className: "h-11 px-3 transition-transform active:scale-[0.98]",
						onClick: async () => d(await v()),
						children: Q.buy(f.packPhotos, S)
					})] })
				]
			}),
			/* @__PURE__ */ $("div", {
				className: "photo",
				children: /* @__PURE__ */ $(un, {
					photo: h,
					sending: i
				})
			}),
			/* @__PURE__ */ $("div", {
				className: "relative flex flex-col gap-2.5 bg-background px-2.5 py-1.5 sm:px-4 sm:py-1",
				children: [
					r.error?.status === 0 && /* @__PURE__ */ $("p", {
						role: "status",
						className: "text-sm text-muted-foreground",
						children: Q.away
					}),
					/* @__PURE__ */ $(en, { message: o ?? (r.error?.status ? r.error.message : null) }),
					/* @__PURE__ */ $("div", {
						className: "flex items-center gap-1.5 sm:gap-2.5",
						children: [
							/* @__PURE__ */ $("label", {
								className: `inline-flex h-11 shrink-0 cursor-pointer items-center gap-1.5 rounded-md bg-primary px-2.5 text-[13px] font-medium text-primary-foreground transition-opacity transition-transform hover:opacity-90 active:scale-[0.98] has-focus-visible:ring-2 has-focus-visible:ring-ring has-focus-visible:ring-offset-2 sm:gap-2 sm:px-4 sm:text-sm ${g || !x ? "pointer-events-none opacity-50" : ""}`,
								children: [
									/* @__PURE__ */ $(Tt, {
										className: "h-4 w-4 shrink-0",
										strokeWidth: 2,
										"aria-hidden": "true"
									}),
									Q.upload,
									/* @__PURE__ */ $("input", {
										type: "file",
										accept: "image/*",
										className: "sr-only",
										disabled: g || !x,
										onChange: (e) => {
											let t = e.target.files?.[0];
											e.target.value = "", t && y(t);
										}
									})
								]
							}),
							/* @__PURE__ */ $("div", {
								className: "flex shrink-0 items-center gap-1 sm:gap-2",
								role: "group",
								"aria-label": Q.try,
								children: sn.map((t, n) => /* @__PURE__ */ $("button", {
									type: "button",
									"aria-label": Q[t],
									"aria-pressed": e && m[n] === h,
									disabled: i !== null || !e && (g || !x),
									onClick: async () => {
										e ? l(m[n].id) : y(await (await cutoutFetch(`/samples/${t}.jpg`)).blob());
									},
									className: "h-11 w-11 shrink-0 cursor-pointer overflow-hidden rounded-sm border border-border transition-colors transition-transform hover:border-foreground active:scale-95 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:pointer-events-none disabled:opacity-50 aria-pressed:border-foreground aria-pressed:ring-1 aria-pressed:ring-foreground sm:w-14",
									children: /* @__PURE__ */ $("img", {
										src: m[n]?.original.url ?? `/samples/${t}.jpg`,
										alt: "",
										className: "h-full w-full object-cover"
									})
								}, t))
							}),
							h?.cutout && /* @__PURE__ */ $("a", {
								href: h.cutout.url,
								download: "cutout.png",
								"aria-label": Q.download,
								className: "ml-auto inline-flex h-11 min-w-11 items-center justify-center gap-2 rounded-md border border-input text-sm font-medium transition-colors transition-transform hover:bg-accent active:scale-[0.98] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring sm:px-4",
								children: [/* @__PURE__ */ $(yt, {
									className: "h-4 w-4 shrink-0",
									strokeWidth: 2,
									"aria-hidden": "true"
								}), /* @__PURE__ */ $("span", {
									className: "hidden sm:inline",
									children: Q.download
								})]
							})
						]
					}),
					(p.length > 1 || e && p[0] && h !== p[0]) && /* @__PURE__ */ $("ul", {
						className: e ? "absolute bottom-full left-1/2 mb-3 flex -translate-x-1/2 gap-1.5" : "flex gap-2 overflow-x-auto border-t border-border pt-3",
						children: p.map((t) => /* @__PURE__ */ $("li", { children: /* @__PURE__ */ $("button", {
							type: "button",
							"aria-label": `${Q.after} ${t.id}`,
							"aria-pressed": t === h,
							onClick: () => l(t.id),
							className: `checker cursor-pointer overflow-hidden rounded-sm border border-border aria-pressed:border-foreground ${e ? "h-11 w-14" : "h-16 w-20"}`,
							children: /* @__PURE__ */ $("img", {
								src: (t.cutout ?? t.original).url,
								alt: "",
								className: "h-full w-full object-contain"
							})
						}) }, t.id))
					})
				]
			}),
			/* @__PURE__ */ $(an, {
				open: u,
				onClose: () => d(!1),
				title: Q.buy(f?.packPhotos ?? 0, S),
				children: u && r.data && (r.data.canBuy ? /* @__PURE__ */ $(dn, {}) : /* @__PURE__ */ $("p", {
					role: "status",
					className: "text-sm",
					children: Q.noStripe
				}))
			})
		]
	});
}
function un({ photo: e, sending: t }) {
	return !t && e?.cutout ? /* @__PURE__ */ $(Xt, {
		before: e.original.url,
		after: e.cutout.url
	}, e.id) : /* @__PURE__ */ $("div", {
		className: "relative aspect-3/2 overflow-hidden rounded-md bg-muted sm:aspect-16/9",
		children: [/* @__PURE__ */ $("img", {
			src: t ?? e?.original.url ?? "/samples/dog.jpg",
			alt: "",
			className: "h-full w-full object-contain"
		}), (t || e) && /* @__PURE__ */ $("p", {
			role: "status",
			className: "absolute bottom-3 left-3 flex items-center gap-2 rounded-sm bg-foreground px-3 py-2 text-sm text-background",
			children: [/* @__PURE__ */ $(xt, {
				className: "h-4 w-4 animate-spin",
				"aria-hidden": "true"
			}), Q.working]
		})]
	});
}
function dn() {
	let { user: e, loading: t } = Kt(), [n, r] = R(null), { job: i } = qt(n), [a, o] = R(null), [s, c] = R(!1);
	z(() => {
		e && G.buy().then((e) => Ot(e) ? r(e.job) : location.assign(String(e)), (e) => o(e.message));
	}, [e?.id]), z(() => {
		i?.state === "done" && i.result && location.assign(i.result);
	}, [i?.state]);
	async function l(e) {
		e.preventDefault();
		let t = new FormData(e.currentTarget), n = (e) => String(t.get(e));
		o(null), c(!0);
		try {
			await Wt.signup({
				name: n("name"),
				email: n("email"),
				password: n("password")
			});
		} catch (e) {
			o(e instanceof K ? e.message : Q.failed);
		} finally {
			c(!1);
		}
	}
	return a && e ? /* @__PURE__ */ $(en, { message: a }) : i && [
		"unset",
		"stuck",
		"failed"
	].includes(i.state) ? /* @__PURE__ */ $("p", {
		role: "status",
		className: "text-sm",
		children: i.state === "unset" ? Q.noStripe : Q.failed
	}) : t || e ? /* @__PURE__ */ $(xt, {
		className: "h-5 w-5 animate-spin",
		"aria-label": "…"
	}) : /* @__PURE__ */ $("form", {
		onSubmit: l,
		className: "space-y-4",
		children: [
			/* @__PURE__ */ $("p", {
				className: "text-sm",
				children: [Q.signUp, /* @__PURE__ */ $("span", {
					className: "block text-muted-foreground",
					children: Q.signUpWhy
				})]
			}),
			/* @__PURE__ */ $(en, { message: a }),
			/* @__PURE__ */ $($t, {
				id: "name",
				label: Q.name,
				children: /* @__PURE__ */ $(on, {
					id: "name",
					name: "name",
					autoComplete: "name",
					required: !0
				})
			}),
			/* @__PURE__ */ $($t, {
				id: "email",
				label: Q.email,
				children: /* @__PURE__ */ $(on, {
					id: "email",
					name: "email",
					type: "email",
					autoComplete: "email",
					required: !0
				})
			}),
			/* @__PURE__ */ $($t, {
				id: "password",
				label: Q.password,
				children: /* @__PURE__ */ $(on, {
					id: "password",
					name: "password",
					type: "password",
					minLength: 10,
					autoComplete: "new-password",
					required: !0
				})
			}),
			/* @__PURE__ */ $(rn, {
				type: "submit",
				disabled: s,
				className: "h-11 w-full",
				children: Q.create
			})
		]
	});
}
// \0virtual:pictures
var fn = {
	small: {
		"/m/a/dog.46672acb.jpg": {
			mob: "/m/a/dog-mob.62f480e0.avif",
			page: "/m/a/dog.9247ccc3.avif",
			big: "/m/a/dog-big.e2f4a100.avif",
			thumb: "/m/a/dog-thumb.b0d2873d.avif"
		},
		"/m/a/dog.b04bcedc.png": {
			mob: "/m/a/dog-cut-mob.d1e97d72.avif",
			page: "/m/a/dog-cut.fd7bd30e.avif",
			big: "/m/a/dog-cut-big.99cf8a6a.avif",
			thumb: "/m/a/dog-cut-thumb.f593f690.avif"
		},
		"/m/a/boots.8dbe11d3.jpg": {
			mob: "/m/a/boots-mob.b9ae6ff7.avif",
			page: "/m/a/boots.2b04aa3d.avif",
			big: "/m/a/boots-big.3d869f11.avif",
			thumb: "/m/a/boots-thumb.553eb413.avif"
		},
		"/m/a/boots.e5d157a1.png": {
			mob: "/m/a/boots-cut-mob.90ed7896.avif",
			page: "/m/a/boots-cut.b831378b.avif",
			big: "/m/a/boots-cut-big.44bdd64b.avif",
			thumb: "/m/a/boots-cut-thumb.76984e91.avif"
		},
		"/m/a/chair.726d43c4.jpg": {
			mob: "/m/a/chair-mob.a0abf22d.avif",
			page: "/m/a/chair.1098dc08.avif",
			big: "/m/a/chair-big.7f448635.avif",
			thumb: "/m/a/chair-thumb.ad9ce55b.avif"
		},
		"/m/a/chair.ae6a318b.png": {
			mob: "/m/a/chair-cut-mob.613ea8ea.avif",
			page: "/m/a/chair-cut.adec6bb0.avif",
			big: "/m/a/chair-cut-big.e33091a7.avif",
			thumb: "/m/a/chair-cut-thumb.729a834d.avif"
		}
	},
	account: {
		left: 3,
		packPhotos: 20,
		packCents: 500,
		canBuy: !1,
		photos: [
			{
				id: -1,
				original: {
					id: "dog",
					name: "dog.jpg",
					type: "image/jpeg",
					size: 299489,
					url: "/m/a/dog.46672acb.jpg"
				},
				cutout: {
					id: "dog",
					name: "dog.png",
					type: "image/png",
					size: 3493130,
					url: "/m/a/dog.b04bcedc.png"
				}
			},
			{
				id: -2,
				original: {
					id: "boots",
					name: "boots.jpg",
					type: "image/jpeg",
					size: 156400,
					url: "/m/a/boots.8dbe11d3.jpg"
				},
				cutout: {
					id: "boots",
					name: "boots.png",
					type: "image/png",
					size: 2421505,
					url: "/m/a/boots.e5d157a1.png"
				}
			},
			{
				id: -3,
				original: {
					id: "chair",
					name: "chair.jpg",
					type: "image/jpeg",
					size: 134668,
					url: "/m/a/chair.726d43c4.jpg"
				},
				cutout: {
					id: "chair",
					name: "chair.png",
					type: "image/png",
					size: 1515442,
					url: "/m/a/chair.ae6a318b.png"
				}
			}
		]
	}
}, pn = t.vnode;
t.vnode = (e) => {
	pn?.(e);
	let t = e.type === "img" && fn.small[e.props.src];
	t && (e.props.draggable !== !1 && e.props.class.includes("object-cover") ? e.props.src = t.thumb : Object.assign(e.props, {
		src: t.page,
		srcSet: `${t.mob} 680w, ${t.page} 960w, ${t.big} 1440w`,
		sizes: "(max-width:640px) calc(100vw - 32px), 640px",
		fetchPriority: "high"
	}));
};
var mn = "/m/cutout";
Object.assign(globalThis, {
	cutoutFetch: async (e, t) => {
		if (e === "/api/blade/errors") return new Response();
		let n = await globalThis.fetch(mn + e, t);
		return new Response((await n.text()).replaceAll("\"/api/", `"${mn}/api/`), n);
	},
	CutoutEvents: class extends (globalThis.EventSource ?? Object) {
		constructor(e) {
			super(mn + e);
		}
	}
});
var hn = /* @__PURE__ */ $(ln, { recorded: fn.account });
typeof document < "u" && ue(hn, document.querySelector(".cutout"));
export { hn as page };
