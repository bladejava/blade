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
	for (var e, n, i, a, s, c, l, u = 1; r.length;) r.length > u && r.sort(o), e = r.shift(), u = r.length, e.__d && (i = void 0, a = void 0, s = (a = (n = e).__v).__e, c = [], l = [], n.__P && ((i = g({}, a)).__v = a.__v + 1, t.vnode && t.vnode(i), N(n.__P, i, a, n.__n, n.__P.namespaceURI, 32 & a.__u ? [s] : null, c, s ?? S(a), !!(32 & a.__u), l), i.__v = a.__v, i.__.__k[i.__i] = i, te(c, i, l), a.__e = a.__ = null, i.__e != s && C(i)));
	T.__r = 0;
}
function ee(e, t, n, r, i, a, o, s, c, l, u) {
	var d, m, h, g, _, v, y, b = r && r.__k || p, x = t.length;
	for (c = E(n, t, b, c, x), d = 0; d < x; d++) (h = n.__k[d]) != null && (m = h.__i == -1 ? f : b[h.__i] || f, h.__i = d, v = N(e, h, m, i, a, o, s, c, l, u), g = h.__e, h.ref && m.ref != h.ref && (m.ref && F(m.ref, null, h), u.push(h.ref, h.__c || g, h)), _ == null && g != null && (_ = g), (y = !!(4 & h.__u)) || m.__k === h.__k ? c = D(h, c, e, y) : typeof h.type == "function" && v !== void 0 ? c = v : g && (c = g.nextSibling), h.__u &= -7);
	return n.__e = _, c;
}
function E(e, t, n, r, i) {
	var a, o, s, c, l, u = n.length, d = u, f = 0;
	for (e.__k = Array(i), a = 0; a < i; a++) (o = t[a]) != null && typeof o != "boolean" && typeof o != "function" ? (c = a + f, (o = e.__k[a] = typeof o == "string" || typeof o == "number" || typeof o == "bigint" || o.constructor == String ? y(null, o, null, null, null) : h(o) ? y(b, { children: o }, null, null, null) : o.constructor == null && o.__b > 0 ? y(o.type, o.props, o.key, o.ref ? o.ref : null, o.__v) : o).__ = e, o.__b = e.__b + 1, s = null, (l = o.__i = k(o, n, c, d)) != -1 && (d--, (s = n[l]) && (s.__u |= 2)), s == null || s.__v == null ? (l == -1 && (i > u ? f-- : i < u && f++), typeof o.type != "function" && (o.__u |= 4)) : l != c && (l == c - 1 ? f-- : l == c + 1 ? f++ : (l > c ? f-- : f++, o.__u |= 4))) : e.__k[a] = null;
	if (d) for (a = 0; a < u; a++) (s = n[a]) != null && !(2 & s.__u) && (s.__e == r && (r = S(s)), ie(s, s));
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
function k(e, t, n, r) {
	var i, a, o, s = e.key, c = e.type, l = t[n], u = l != null && !(2 & l.__u);
	if (l === null && e.key == null || u && s == l.key && c == l.type) return n;
	if (r > +!!u) {
		for (i = n - 1, a = n + 1; i >= 0 || a < t.length;) if ((l = t[o = i >= 0 ? i-- : a++]) != null && !(2 & l.__u) && s == l.key && c == l.type) return o;
	}
	return -1;
}
function A(e, t, n) {
	t[0] == "-" ? e.setProperty(t, n ?? "") : e[t] = n == null ? "" : typeof n != "number" || m.test(t) ? n : n + "px";
}
function j(e, t, n, r, i) {
	var a, o;
	e: if (t == "style") {
		if (typeof n == "string") e.style.cssText = n;
		else {
			if (typeof r == "string" && (e.style.cssText = r = ""), r) for (t in r) n && t in n || A(e.style, t, "");
			if (n) for (t in n) r && n[t] == r[t] || A(e.style, t, n[t]);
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
function M(e) {
	return function(n) {
		if (this.l) {
			var r = this.l[n.type + e];
			if (n.t == null) n.t = c++;
			else if (n.t < r.u) return;
			return r(t.event ? t.event(n) : n);
		}
	};
}
function N(e, n, r, i, a, o, s, c, l, u) {
	var d, f, p, m, v, y, S, C, w, T, E, D, O, k, A, j, M, N = n.type;
	if (n.constructor != null) return null;
	128 & r.__u && (l = !!(32 & r.__u), o = [c = n.__e = r.__e]), (d = t.__b) && d(n);
	e: if (typeof N == "function") try {
		if (C = n.props, w = "prototype" in N && N.prototype.render, T = (d = N.contextType) && i[d.__c], E = d ? T ? T.props.value : d.__ : i, r.__c ? S = (f = n.__c = r.__c).__ = f.__E : (w ? n.__c = f = new N(C, E) : (n.__c = f = new x(C, E), f.constructor = N, f.render = ae), T && T.sub(f), f.props = C, f.state || (f.state = {}), f.context = E, f.__n = i, p = f.__d = !0, f.__h = [], f._sb = []), w && f.__s == null && (f.__s = f.state), w && N.getDerivedStateFromProps != null && (f.__s == f.state && (f.__s = g({}, f.__s)), g(f.__s, N.getDerivedStateFromProps(C, f.__s))), m = f.props, v = f.state, f.__v = n, p) w && N.getDerivedStateFromProps == null && f.componentWillMount != null && f.componentWillMount(), w && f.componentDidMount != null && f.__h.push(f.componentDidMount);
		else {
			if (w && N.getDerivedStateFromProps == null && C !== m && f.componentWillReceiveProps != null && f.componentWillReceiveProps(C, E), !f.__e && f.shouldComponentUpdate != null && !1 === f.shouldComponentUpdate(C, f.__s, E) || n.__v == r.__v) {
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
		if (f.context = E, f.props = C, f.__P = e, f.__e = !1, O = t.__r, k = 0, w) {
			for (f.state = f.__s, f.__d = !1, O && O(n), d = f.render(f.props, f.state, f.context), A = 0; A < f._sb.length; A++) f.__h.push(f._sb[A]);
			f._sb = [];
		} else do
			f.__d = !1, O && O(n), d = f.render(f.props, f.state, f.context), f.state = f.__s;
		while (f.__d && ++k < 25);
		f.state = f.__s, f.getChildContext != null && (i = g(g({}, i), f.getChildContext())), w && !p && f.getSnapshotBeforeUpdate != null && (y = f.getSnapshotBeforeUpdate(m, v)), j = d, d != null && d.type === b && d.key == null && (j = ne(d.props.children)), c = ee(e, h(j) ? j : [j], n, r, i, a, o, s, c, l, u), f.base = n.__e, n.__u &= -161, f.__h.length && s.push(f), S && (f.__E = f.__ = null);
	} catch (e) {
		if (n.__v = null, l || o != null) {
			if (e.then) {
				for (n.__u |= l ? 160 : 128; c && c.nodeType == 8 && c.nextSibling;) c = c.nextSibling;
				o[o.indexOf(c)] = null, n.__e = c;
			} else {
				for (M = o.length; M--;) _(o[M]);
				P(n);
			}
		} else n.__e = r.__e, n.__k = r.__k, e.then || P(n);
		t.__e(e, n, r);
	}
	else o == null && n.__v == r.__v ? (n.__k = r.__k, n.__e = r.__e) : c = n.__e = re(r.__e, n, r, i, a, o, s, l, u);
	return (d = t.diffed) && d(n), 128 & n.__u ? void 0 : c;
}
function P(e) {
	e && e.__c && (e.__c.__e = !0), e && e.__k && e.__k.forEach(P);
}
function te(e, n, r) {
	for (var i = 0; i < r.length; i++) F(r[i], r[++i], r[++i]);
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
function ne(e) {
	return typeof e != "object" || !e || e.__b && e.__b > 0 ? e : h(e) ? e.map(ne) : g({}, e);
}
function re(n, r, i, a, o, s, c, l, u) {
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
				j(n, d, null, v, o);
			}
		}
		for (d in C) v = C[d], d == "children" ? g = v : d == "dangerouslySetInnerHTML" ? p = v : d == "value" ? y = v : d == "checked" ? b = v : l && typeof v != "function" || x[d] === v || j(n, d, v, x[d], o);
		if (p) l || m && (p.__html == m.__html || p.__html == n.innerHTML) || (n.innerHTML = p.__html), r.__k = [];
		else if (m && (n.innerHTML = ""), ee(r.type == "template" ? n.content : n, h(g) ? g : [g], r, i, a, w == "foreignObject" ? "http://www.w3.org/1999/xhtml" : o, s, c, s ? s[0] : i.__k && S(i, 0), l, u), s != null) for (d = s.length; d--;) _(s[d]);
		l || (d = "value", w == "progress" && y == null ? n.removeAttribute("value") : y != null && (y !== n[d] || w == "progress" && !y || w == "option" && y != x[d]) && j(n, d, y, x[d], o), d = "checked", b != null && b != n[d] && j(n, d, b, x[d], o));
	}
	return n;
}
function F(e, n, r) {
	try {
		if (typeof e == "function") {
			var i = typeof e.__u == "function";
			i && e.__u(), i && n == null || (e.__u = e(n));
		} else e.current = n;
	} catch (e) {
		t.__e(e, r);
	}
}
function ie(e, n, r) {
	var i, a;
	if (t.unmount && t.unmount(e), (i = e.ref) && (i.current && i.current != e.__e || F(i, null, n)), (i = e.__c) != null) {
		if (i.componentWillUnmount) try {
			i.componentWillUnmount();
		} catch (e) {
			t.__e(e, n);
		}
		i.base = i.__P = null;
	}
	if (i = e.__k) for (a = 0; a < i.length; a++) i[a] && ie(i[a], n, r || typeof e.type != "function");
	r || _(e.__e), e.__c = e.__ = e.__e = void 0;
}
function ae(e, t, n) {
	return this.constructor(e, n);
}
function oe(n, r, i) {
	var a, o, s, c;
	r == document && (r = document.documentElement), t.__ && t.__(n, r), o = (a = typeof i == "function") ? null : i && i.__k || r.__k, s = [], c = [], N(r, n = (!a && i || r).__k = v(b, null, [n]), o || f, f, r.namespaceURI, !a && i ? [i] : o ? null : r.firstChild ? e.call(r.childNodes) : null, s, !a && i ? i : o ? o.__e : r.firstChild, a, c), te(s, n, c);
}
function se(e) {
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
}, T.__r = 0, s = /(PointerCapture)$|Capture$/i, c = 0, l = M(!1), u = M(!0), d = 0;
var I, L, R, ce, z = 0, le = [], B = t, ue = B.__b, de = B.__r, fe = B.diffed, pe = B.__c, me = B.unmount, he = B.__;
function V(e, t) {
	B.__h && B.__h(L, e, z || t), z = 0;
	var n = L.__H || (L.__H = {
		__: [],
		__h: []
	});
	return e >= n.__.length && n.__.push({}), n.__[e];
}
function H(e) {
	return z = 1, ge(Te, e);
}
function ge(e, t, n) {
	var r = V(I++, 2);
	if (r.t = e, !r.__c && (r.__ = [n ? n(t) : Te(void 0, t), function(e) {
		var t = r.__N ? r.__N[0] : r.__[0], n = r.t(t, e);
		t !== n && (r.__N = [n, r.__[1]], r.__c.setState({}));
	}], r.__c = L, !L.__f)) {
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
		L.__f = !0;
		var a = L.shouldComponentUpdate, o = L.componentWillUpdate;
		L.componentWillUpdate = function(e, t, n) {
			if (this.__e) {
				var r = a;
				a = void 0, i(e, t, n), a = r;
			}
			o && o.call(this, e, t, n);
		}, L.shouldComponentUpdate = i;
	}
	return r.__N || r.__;
}
function _e(e, t) {
	var n = V(I++, 3);
	!B.__s && we(n.__H, t) && (n.__ = e, n.u = t, L.__H.__h.push(n));
}
function ve(e) {
	return z = 5, ye(function() {
		return { current: e };
	}, []);
}
function ye(e, t) {
	var n = V(I++, 7);
	return we(n.__H, t) && (n.__ = e(), n.__H = t, n.__h = e), n.__;
}
function be(e) {
	var t = L.context[e.__c], n = V(I++, 9);
	return n.c = e, t ? (n.__ ?? (n.__ = !0, t.sub(L)), t.props.value) : e.__;
}
function xe() {
	for (var e; e = le.shift();) if (e.__P && e.__H) try {
		e.__H.__h.forEach(U), e.__H.__h.forEach(W), e.__H.__h = [];
	} catch (t) {
		e.__H.__h = [], B.__e(t, e.__v);
	}
}
B.__b = function(e) {
	L = null, ue && ue(e);
}, B.__ = function(e, t) {
	e && t.__k && t.__k.__m && (e.__m = t.__k.__m), he && he(e, t);
}, B.__r = function(e) {
	de && de(e), I = 0;
	var t = (L = e.__c).__H;
	t && (R === L ? (t.__h = [], L.__h = [], t.__.forEach(function(e) {
		e.__N && (e.__ = e.__N), e.u = e.__N = void 0;
	})) : (t.__h.forEach(U), t.__h.forEach(W), t.__h = [], I = 0)), R = L;
}, B.diffed = function(e) {
	fe && fe(e);
	var t = e.__c;
	t && t.__H && (t.__H.__h.length && (le.push(t) !== 1 && ce === B.requestAnimationFrame || ((ce = B.requestAnimationFrame) || Ce)(xe)), t.__H.__.forEach(function(e) {
		e.u && (e.__H = e.u), e.u = void 0;
	})), R = L = null;
}, B.__c = function(e, t) {
	t.some(function(e) {
		try {
			e.__h.forEach(U), e.__h = e.__h.filter(function(e) {
				return !e.__ || W(e);
			});
		} catch (n) {
			t.some(function(e) {
				e.__h &&= [];
			}), t = [], B.__e(n, e.__v);
		}
	}), pe && pe(e, t);
}, B.unmount = function(e) {
	me && me(e);
	var t, n = e.__c;
	n && n.__H && (n.__H.__.forEach(function(e) {
		try {
			U(e);
		} catch (e) {
			t = e;
		}
	}), n.__H = void 0, t && B.__e(t, n.__v));
};
var Se = typeof requestAnimationFrame == "function";
function Ce(e) {
	var t, n = function() {
		clearTimeout(r), Se && cancelAnimationFrame(t), setTimeout(e);
	}, r = setTimeout(n, 35);
	Se && (t = requestAnimationFrame(n));
}
function U(e) {
	var t = L, n = e.__c;
	typeof n == "function" && (e.__c = void 0, n()), L = t;
}
function W(e) {
	var t = L;
	e.__c = e.__(), L = t;
}
function we(e, t) {
	return !e || e.length !== t.length || t.some(function(t, n) {
		return t !== e[n];
	});
}
function Te(e, t) {
	return typeof t == "function" ? t(e) : t;
}
function Ee(e, t) {
	for (var n in t) e[n] = t[n];
	return e;
}
function De(e, t) {
	for (var n in e) if (n !== "__source" && !(n in t)) return !0;
	for (var r in t) if (r !== "__source" && e[r] !== t[r]) return !0;
	return !1;
}
function Oe(e, t) {
	this.props = e, this.context = t;
}
(Oe.prototype = new x()).isPureReactComponent = !0, Oe.prototype.shouldComponentUpdate = function(e, t) {
	return De(this.props, e) || De(this.state, t);
};
var ke = t.__b;
t.__b = function(e) {
	e.type && e.type.__f && e.ref && (e.props.ref = e.ref, e.ref = null), ke && ke(e);
};
var Ae = typeof Symbol < "u" && Symbol.for && Symbol.for("react.forward_ref") || 3911;
function je(e) {
	function t(t) {
		var n = Ee({}, t);
		return delete n.ref, e(n, t.ref || null);
	}
	return t.$$typeof = Ae, t.render = e, t.prototype.isReactComponent = t.__f = !0, t.displayName = "ForwardRef(" + (e.displayName || e.name) + ")", t;
}
var Me = t.__e;
t.__e = function(e, t, n, r) {
	if (e.then) {
		for (var i, a = t; a = a.__;) if ((i = a.__c) && i.__c) return t.__e ?? (t.__e = n.__e, t.__k = n.__k), i.__c(e, t);
	}
	Me(e, t, n, r);
};
var Ne = t.unmount;
function Pe(e, t, n) {
	return e && (e.__c && e.__c.__H && (e.__c.__H.__.forEach(function(e) {
		typeof e.__c == "function" && e.__c();
	}), e.__c.__H = null), (e = Ee({}, e)).__c != null && (e.__c.__P === n && (e.__c.__P = t), e.__c.__e = !0, e.__c = null), e.__k = e.__k && e.__k.map(function(e) {
		return Pe(e, t, n);
	})), e;
}
function Fe(e, t, n) {
	return e && n && (e.__v = null, e.__k = e.__k && e.__k.map(function(e) {
		return Fe(e, t, n);
	}), e.__c && e.__c.__P === t && (e.__e && n.appendChild(e.__e), e.__c.__e = !0, e.__c.__P = n)), e;
}
function G() {
	this.__u = 0, this.o = null, this.__b = null;
}
function Ie(e) {
	var t = e.__.__c;
	return t && t.__a && t.__a(e);
}
function K() {
	this.i = null, this.l = null;
}
t.unmount = function(e) {
	var t = e.__c;
	t && t.__R && t.__R(), t && 32 & e.__u && (e.type = null), Ne && Ne(e);
}, (G.prototype = new x()).__c = function(e, t) {
	var n = t.__c, r = this;
	r.o ??= [], r.o.push(n);
	var i = Ie(r.__v), a = !1, o = function() {
		a || (a = !0, n.__R = null, i ? i(s) : s());
	};
	n.__R = o;
	var s = function() {
		if (!--r.__u) {
			if (r.state.__a) {
				var e = r.state.__a;
				r.__v.__k[0] = Fe(e, e.__c.__P, e.__c.__O);
			}
			var t;
			for (r.setState({ __a: r.__b = null }); t = r.o.pop();) t.forceUpdate();
		}
	};
	r.__u++ || 32 & t.__u || r.setState({ __a: r.__b = r.__v.__k[0] }), e.then(o, o);
}, G.prototype.componentWillUnmount = function() {
	this.o = [];
}, G.prototype.render = function(e, t) {
	if (this.__b) {
		if (this.__v.__k) {
			var n = document.createElement("div"), r = this.__v.__k[0].__c;
			this.__v.__k[0] = Pe(this.__b, n, r.__O = r.__P);
		}
		this.__b = null;
	}
	var i = t.__a && v(b, null, e.fallback);
	return i && (i.__u &= -33), [v(b, null, t.__a ? null : e.children), i];
};
var Le = function(e, t, n) {
	if (++n[1] === n[0] && e.l.delete(t), e.props.revealOrder && (e.props.revealOrder[0] !== "t" || !e.l.size)) for (n = e.i; n;) {
		for (; n.length > 3;) n.pop()();
		if (n[1] < n[0]) break;
		e.i = n = n[2];
	}
};
(K.prototype = new x()).__a = function(e) {
	var t = this, n = Ie(t.__v), r = t.l.get(e);
	return r[0]++, function(i) {
		var a = function() {
			t.props.revealOrder ? (r.push(i), Le(t, e, r)) : i();
		};
		n ? n(a) : a();
	};
}, K.prototype.render = function(e) {
	this.i = null, this.l = /* @__PURE__ */ new Map();
	var t = O(e.children);
	e.revealOrder && e.revealOrder[0] === "b" && t.reverse();
	for (var n = t.length; n--;) this.l.set(t[n], this.i = [
		1,
		0,
		this.i
	]);
	return e.children;
}, K.prototype.componentDidUpdate = K.prototype.componentDidMount = function() {
	var e = this;
	this.l.forEach(function(t, n) {
		Le(e, n, t);
	});
};
var Re = typeof Symbol < "u" && Symbol.for && Symbol.for("react.element") || 60103, ze = /^(?:accent|alignment|arabic|baseline|cap|clip(?!PathU)|color|dominant|fill|flood|font|glyph(?!R)|horiz|image(!S)|letter|lighting|marker(?!H|W|U)|overline|paint|pointer|shape|stop|strikethrough|stroke|text(?!L)|transform|underline|unicode|units|v|vector|vert|word|writing|x(?!C))[A-Z]/, Be = /^on(Ani|Tra|Tou|BeforeInp|Compo)/, Ve = /[A-Z0-9]/g, He = typeof document < "u", Ue = function(e) {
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
var We = t.event;
function Ge() {}
function Ke() {
	return this.cancelBubble;
}
function qe() {
	return this.defaultPrevented;
}
t.event = function(e) {
	return We && (e = We(e)), e.persist = Ge, e.isPropagationStopped = Ke, e.isDefaultPrevented = qe, e.nativeEvent = e;
};
var Je = {
	enumerable: !1,
	configurable: !0,
	get: function() {
		return this.class;
	}
}, Ye = t.vnode;
t.vnode = function(e) {
	typeof e.type == "string" && function(e) {
		var t = e.props, n = e.type, r = {}, i = n.indexOf("-") === -1;
		for (var a in t) {
			var o = t[a];
			if (!(a === "value" && "defaultValue" in t && o == null || He && a === "children" && n === "noscript" || a === "class" || a === "className")) {
				var s = a.toLowerCase();
				a === "defaultValue" && "value" in t && t.value == null ? a = "value" : a === "download" && !0 === o ? o = "" : s === "translate" && o === "no" ? o = !1 : s[0] === "o" && s[1] === "n" ? s === "ondoubleclick" ? a = "ondblclick" : s !== "onchange" || n !== "input" && n !== "textarea" || Ue(t.type) ? s === "onfocus" ? a = "onfocusin" : s === "onblur" ? a = "onfocusout" : Be.test(a) && (a = s) : s = a = "oninput" : i && ze.test(a) ? a = a.replace(Ve, "-$&").toLowerCase() : o === null && (o = void 0), s === "oninput" && r[a = s] && (a = "oninputCapture"), r[a] = o;
			}
		}
		n == "select" && r.multiple && Array.isArray(r.value) && (r.value = O(t.children).forEach(function(e) {
			e.props.selected = r.value.indexOf(e.props.value) != -1;
		})), n == "select" && r.defaultValue != null && (r.value = O(t.children).forEach(function(e) {
			e.props.selected = r.multiple ? r.defaultValue.indexOf(e.props.value) != -1 : r.defaultValue == e.props.value;
		})), t.class && !t.className ? (r.class = t.class, Object.defineProperty(r, "className", Je)) : (t.className && !t.class || t.class && t.className) && (r.class = r.className = t.className), e.props = r;
	}(e), e.$$typeof = Re, Ye && Ye(e);
};
var Xe = t.__r;
t.__r = function(e) {
	Xe && Xe(e), e.__c;
};
var Ze = t.diffed;
t.diffed = function(e) {
	Ze && Ze(e);
	var t = e.props, n = e.__e;
	n != null && e.type === "textarea" && "value" in t && t.value !== n.value && (n.value = t.value == null ? "" : t.value);
};
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/node_modules/lucide-react/dist/esm/shared/src/utils/toKebabCase.mjs
var Qe = (e) => (e.match(/\d+[xX]\d+|[A-Z]?[a-z]+|[A-Z]|\d+/g) ?? []).join("-").toLowerCase();
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/node_modules/lucide-react/dist/esm/shared/src/utils/toLucideIconData.mjs
function $e(e, t, n = []) {
	if (t == null) throw Error("[lucide]: iconNode is required when icon name is used");
	return {
		name: Qe(e),
		size: 24,
		node: t,
		...n.length > 0 ? { aliases: n } : {}
	};
}
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/node_modules/lucide-react/dist/esm/shared/src/utils/toCamelCase.mjs
var et = (e) => {
	let t = "", n = !1;
	for (let r of e) r === "-" || r === "_" || r <= " " ? n = t.length > 0 : (t.length === 0 ? t += r.toLowerCase() : t += n ? r.toUpperCase() : r, n = !1);
	return t;
}, tt = (e) => {
	let t = et(e);
	return t.charAt(0).toUpperCase() + t.slice(1);
}, q = (...e) => {
	let t = /* @__PURE__ */ new Set();
	for (let n of e) if (typeof n == "string") for (let e of n.split(/\s+/)) e && t.add(e);
	return [...t].join(" ");
}, J = {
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
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/node_modules/lucide-react/dist/esm/shared/src/build/buildLucideIconNode.mjs
function Y(e) {
	return e != null;
}
function nt(e, t = {}) {
	let n = t.attributeNames ?? {}, r = (e) => n[e] ?? e, i = e.size ?? e.width ?? J.width, a = e.size ?? e.height ?? J.height, o = e.aliases?.filter((e) => typeof e == "string" && e.trim() !== "").map((e) => `lucide-${e}`) ?? [], s = [...e.name ? [`lucide-${e.name}`] : [], ...o], c = t.className?.split(" ").filter(Boolean) ?? [], l = t.includeDefaultClasses === !1 ? q(...c) : q("lucide", ...s, ...c), u = t.strokeWidth ?? J["stroke-width"];
	if (t.absoluteStrokeWidth) {
		let n = Number(u) * Number(e.size ?? e.width ?? J.width) / Number(t.size ?? t.width ?? J.width);
		Number.isFinite(n) && (u = n);
	}
	return [
		"svg",
		{
			...Object.entries(J).reduce((e, [t, n]) => (e[r(t)] = n, e), {}),
			..."color" in t && t.color && { [r("stroke")]: t.color },
			..."size" in t && Y(t.size) && {
				[r("width")]: t.size,
				[r("height")]: t.size
			},
			..."width" in t && Y(t.width) && { [r("width")]: t.width },
			..."height" in t && Y(t.height) && { [r("height")]: t.height },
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
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/node_modules/lucide-react/dist/esm/shared/src/build/buildLucideIconForReact.mjs
function rt(e, t = {}) {
	return nt(e, {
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
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/node_modules/lucide-react/dist/esm/shared/src/utils/hasA11yProp.mjs
var it = (e) => {
	if (typeof e != "object" || !e) return !1;
	for (let t in e) if (Object.prototype.hasOwnProperty.call(e, t) && (t.startsWith("aria-") || t === "role" || t === "title") && e[t] != null) return !0;
	return !1;
}, at = se({}), ot = () => be(at), st = je(({ color: e, size: t, width: n, height: r, strokeWidth: i, absoluteStrokeWidth: a, nonScalingStroke: o, className: s = "", children: c, iconNode: l = [], icon: u = {
	node: l,
	aliases: [],
	size: 24
}, ...d }, f) => {
	let { size: p = 24, strokeWidth: m = 2, absoluteStrokeWidth: h = !1, nonScalingStroke: g = !1, color: _ = "currentColor", className: y = "" } = ot() ?? {}, b = it(d), [x, S, C = []] = rt(u, {
		color: e ?? _,
		width: n ?? t ?? p,
		height: r ?? t ?? p,
		strokeWidth: i ?? m,
		absoluteStrokeWidth: a ?? h,
		nonScalingStroke: o ?? g,
		className: q(y, s),
		hasA11yProp: b,
		attributes: d
	});
	return v(x, {
		ref: f,
		...S
	}, [...C.map(([e, t]) => v(e, t)), ...Array.isArray(c) ? c : [c]]);
});
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/node_modules/lucide-react/dist/esm/createLucideIcon.mjs
function X(e, t = [], n = []) {
	let r = typeof e == "string" ? $e(e, t, n) : e, i = je(({ className: e, ...t }, n) => v(st, {
		ref: n,
		icon: r,
		className: e,
		...t
	}));
	return r.name && (i.displayName = tt(r.name)), i;
}
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/node_modules/lucide-react/dist/esm/icons/arrow-left.mjs
var ct = {
	name: "arrow-left",
	size: 24,
	node: [["path", {
		d: "m12 19-7-7 7-7",
		key: "1l729n"
	}], ["path", {
		d: "M19 12H5",
		key: "x3x0zl"
	}]]
};
ct.node;
var lt = X(ct), ut = {
	name: "book-open",
	size: 24,
	node: [["path", {
		d: "M12 5v16",
		key: "1f6ucr"
	}], ["path", {
		d: "M20.001 19A2 2 0 0 0 22 17V5a2 2 0 0 0-1.999-2L16 3.002A5 5 0 0 0 12 5a5 5 0 0 0-4-2H4a2 2 0 0 0-2 2v12a2 2 0 0 0 1.999 2H8a5 5 0 0 1 4 2 5 5 0 0 1 4-2z",
		key: "1hjely"
	}]]
};
ut.node;
var dt = X(ut), ft = {
	name: "check",
	size: 24,
	node: [["path", {
		d: "M20 6 9 17l-5-5",
		key: "1gmf2c"
	}]]
};
ft.node;
var pt = X(ft), mt = {
	name: "chevron-right",
	size: 24,
	node: [["path", {
		d: "m9 18 6-6-6-6",
		key: "mthhwq"
	}]]
};
mt.node;
var ht = X(mt), gt = {
	name: "file-text",
	size: 24,
	node: [
		["path", {
			d: "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z",
			key: "1oefj6"
		}],
		["path", {
			d: "M14 2v5a1 1 0 0 0 1 1h5",
			key: "wfsgrz"
		}],
		["path", {
			d: "M10 9H8",
			key: "b1mrlr"
		}],
		["path", {
			d: "M16 13H8",
			key: "t4e002"
		}],
		["path", {
			d: "M16 17H8",
			key: "z1uh3a"
		}]
	]
};
gt.node;
var _t = X(gt), vt = {
	name: "loader-circle",
	size: 24,
	node: [["path", {
		d: "M21 12a9 9 0 1 1-6.219-8.56",
		key: "13zald"
	}]],
	aliases: ["loader-2"]
};
vt.node;
var yt = X(vt);
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/src/lib/utils.ts
function Z(...e) {
	return e.filter(Boolean).join(" ");
}
var bt = 0;
Array.isArray;
function Q(e, n, r, i, a, o) {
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
		__v: --bt,
		__i: -1,
		__u: 0,
		__source: a,
		__self: o
	};
	if (typeof e == "function" && (s = e.defaultProps)) for (c in s) l[c] === void 0 && (l[c] = s[c]);
	return t.vnode && t.vnode(u), u;
}
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/src/components/wiki.tsx
function xt({ pages: e, open: t, onOpen: n, words: r, action: i, more: a, children: o, className: s }) {
	let c = e.find((e) => e.id === t) ?? e[0], l = t === null && !o;
	return /* @__PURE__ */ Q("div", {
		className: Z("flex flex-col bg-background text-foreground", s),
		children: [/* @__PURE__ */ Q("header", {
			className: "flex h-11 shrink-0 items-center gap-3 border-b border-border px-4 sm:h-12",
			children: [
				/* @__PURE__ */ Q("div", {
					className: Z("items-center gap-3 sm:flex", l ? "flex" : "hidden"),
					children: [/* @__PURE__ */ Q(dt, {
						className: "h-4 w-4 shrink-0",
						strokeWidth: 2,
						"aria-hidden": "true"
					}), /* @__PURE__ */ Q("p", {
						className: "text-sm font-semibold tracking-tight",
						children: "Wiki"
					})]
				}),
				!l && /* @__PURE__ */ Q("button", {
					type: "button",
					onClick: () => n(null),
					className: "flex h-11 cursor-pointer items-center gap-2 rounded-md px-2 -ml-2 text-sm font-medium transition-colors hover:bg-accent active:scale-[0.98] focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none sm:hidden",
					children: [/* @__PURE__ */ Q(lt, {
						className: "h-4 w-4 shrink-0",
						strokeWidth: 2,
						"aria-hidden": "true"
					}), r.back]
				}),
				i && /* @__PURE__ */ Q("div", {
					className: "ml-auto",
					children: i
				})
			]
		}), /* @__PURE__ */ Q("div", {
			className: "flex min-h-0 flex-1",
			children: [/* @__PURE__ */ Q("nav", {
				className: Z("w-full shrink-0 overflow-y-auto border-border p-2 sm:block sm:w-48 sm:border-r", !l && "hidden"),
				children: [/* @__PURE__ */ Q(Ct, {
					title: r.pages,
					children: e.map((e) => /* @__PURE__ */ Q(wt, {
						current: !o && e === c,
						onClick: () => n(e.id),
						children: e.title
					}, e.id))
				}), a]
			}), /* @__PURE__ */ Q("div", {
				className: Z("min-w-0 flex-1 overflow-y-auto p-3.5 sm:block sm:p-5", l && "hidden"),
				children: o ?? (c && /* @__PURE__ */ Q(St, { page: c }))
			})]
		})]
	});
}
function St({ page: e }) {
	return /* @__PURE__ */ Q("article", {
		className: "max-w-prose",
		children: [/* @__PURE__ */ Q("h2", {
			className: "text-xl font-semibold tracking-tight",
			children: e.title
		}), /* @__PURE__ */ Q("p", {
			className: "mt-3 text-base leading-relaxed wrap-anywhere whitespace-pre-line",
			children: e.text
		})]
	});
}
function Ct({ title: e, children: t }) {
	return /* @__PURE__ */ Q("div", {
		className: "pb-2",
		children: [/* @__PURE__ */ Q("p", {
			className: "px-2 py-1.5 text-sm text-muted-foreground",
			children: e
		}), t]
	});
}
function wt({ current: e, onClick: t, children: n }) {
	return /* @__PURE__ */ Q("button", {
		type: "button",
		"aria-current": e || void 0,
		onClick: t,
		className: Z("flex min-h-11 w-full cursor-pointer items-center rounded-md px-2 py-1.5 text-left text-sm text-balance transition-colors hover:bg-accent active:scale-[0.99] focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none focus-visible:ring-inset", e && "sm:bg-accent sm:font-medium"),
		children: n
	});
}
// ../../../.t3/worktrees/blade/t3-6a4c0cc1-874f274dde98e8bb/examples/wiki/web/src/components/ui/button.tsx
var Tt = {
	default: "bg-primary text-primary-foreground hover:opacity-90",
	secondary: "bg-secondary text-secondary-foreground hover:bg-secondary/80",
	outline: "border border-input bg-background text-foreground hover:bg-accent hover:text-accent-foreground",
	ghost: "text-muted-foreground hover:bg-accent hover:text-foreground",
	destructive: "bg-destructive text-destructive-foreground hover:opacity-90"
}, Et = {
	default: "h-9 px-3.5 text-sm",
	sm: "h-8 px-3 text-xs",
	icon: "h-8 w-8 p-0"
};
function Dt({ className: e, variant: t = "default", size: n = "default", type: r = "button", ...i }) {
	return /* @__PURE__ */ Q("button", {
		type: r,
		className: Z("inline-flex shrink-0 cursor-pointer items-center justify-center gap-1.5 rounded-md font-medium whitespace-nowrap transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50", Tt[t], Et[n], e),
		...i
	});
}
var Ot = {
	en: {
		pages: "Pages",
		back: "All pages",
		add: "New page",
		edit: "Edit",
		title: "Title",
		text: "Text",
		save: "Save",
		cancel: "Cancel",
		empty: "Nothing here yet. Write the first page.",
		email: "Email",
		password: "Password",
		signIn: "Sign in",
		signUp: "Create an account",
		failed: "That did not work. Try again."
	},
	zh: {
		pages: "文档",
		back: "全部文档",
		add: "新建",
		edit: "修改",
		title: "标题",
		text: "正文",
		save: "保存",
		cancel: "取消",
		empty: "还没有文档，来写第一篇。",
		email: "邮箱",
		password: "密码",
		signIn: "登录",
		signUp: "注册账号",
		failed: "没成功，再试一次。"
	}
};
navigator.language.startsWith("zh");
var kt = {
	en: {
		pages: [
			{
				id: 1,
				title: "Releases",
				text: "We release Monday to Thursday, before 4 pm.\n\nNothing goes out on a Friday. If it breaks, nobody is here on Saturday to fix it.\n\nOne exception: customers cannot pay or cannot sign in. Then fix it right away, on any day. Two people read the change first, and one of them stays online for an hour after it.",
				version: 4
			},
			{
				id: 2,
				title: "Site is down",
				text: "1. Open the status page of our host. If it is red, it is them. Go to step 3.\n2. If it is green, go back to the last release. Look for the cause later.\n3. Write one line in #help: what is broken, since when, who is on it.\n4. Answer customers within 15 minutes, even if you only know that it is down.\n\nThe next day, write down what happened. No names.",
				version: 4
			},
			{
				id: 3,
				title: "Time off",
				text: "Everybody has 28 days a year, plus public holidays.\n\nOne or two days: tell the team the day before. A week or more: tell us a month ahead, so that somebody can take over your customers.\n\nUp to 5 days move to the next year. Use them before the end of March.",
				version: 4
			},
			{
				id: 4,
				title: "Expenses",
				text: "Books and courses: up to $300 a year, nobody has to say yes.\n\nTrains and hotels: ask Mia first.\n\nSend the receipt to Mia before the 25th, and the money comes with your next salary. Without a receipt we cannot pay it back.",
				version: 4
			}
		],
		asked: [{
			question: "Can I release the new prices page on Friday?",
			calls: [{
				tool: "mcp__wiki__search",
				input: { words: ["release"] },
				result: "[{\"id\":1,\"title\":\"Releases\",\"text\":\"We release Monday to Thursday, before 4 pm.\\n\\nNothing goes out on a Friday. If it breaks, nobody is here on Saturday to fix it.\\n\\nOne exception: customers cannot pay or cannot sign in. Then fix it right away, on any day. Two people read the change first, and one of them stays online for an hour after it.\",\"version\":4},{\"id\":2,\"title\":\"Site is down\",\"text\":\"1. Open the status page of our host. If it is red, it is them. Go to step 3.\\n2. If it is green, go back to the last release. Look for the cause later.\\n3. Write one line in #help: what is broken, since when, who is on it.\\n4. Answer customers within 15 minutes, even if you only know that it is down.\\n\\nThe next day, write down what happened. No names.\",\"version\":4}]"
			}],
			answer: "No, nothing goes out on a Friday, so release the new prices page Monday to Thursday before 4 pm. The only exception is a fix for customers who cannot pay or sign in, which a new prices page would not normally be.\n\n[Releases](#1)"
		}, {
			question: "I bought a $40 book. How do I get the money back?",
			calls: [
				{
					tool: "mcp__wiki__search",
					input: { words: ["book"] },
					result: "[{\"id\":4,\"title\":\"Expenses\",\"text\":\"Books and courses: up to $300 a year, nobody has to say yes.\\n\\nTrains and hotels: ask Mia first.\\n\\nSend the receipt to Mia before the 25th, and the money comes with your next salary. Without a receipt we cannot pay it back.\",\"version\":4}]"
				},
				{
					tool: "mcp__wiki__search",
					input: { words: ["expense"] },
					result: "[{\"id\":4,\"title\":\"Expenses\",\"text\":\"Books and courses: up to $300 a year, nobody has to say yes.\\n\\nTrains and hotels: ask Mia first.\\n\\nSend the receipt to Mia before the 25th, and the money comes with your next salary. Without a receipt we cannot pay it back.\",\"version\":4}]"
				},
				{
					tool: "mcp__wiki__search",
					input: { words: ["reimburse"] },
					result: "[]"
				}
			],
			answer: "Send the receipt to Mia before the 25th, and the money comes with your next salary; without a receipt it can't be paid back. Books need no approval, as long as you stay within $300 a year for books and courses.\n\n[Expenses](#4)"
		}]
	},
	zh: {
		pages: [
			{
				id: 1,
				title: "发版",
				text: "周一到周四发版，下午 4 点前发完。\n\n周五不发。万一出了问题，周六没人修。\n\n只有一种例外：客户付不了钱，或者登录不了。这种情况哪天都马上修，改动先给两个人看过，其中一个人发完后再守一小时。",
				version: 6
			},
			{
				id: 2,
				title: "网站挂了",
				text: "1. 先看云服务商的状态页。红的就是他们的问题，直接做第 3 步。\n2. 绿的就退回上一版，原因以后再查。\n3. 在「求助」群里写一句：什么坏了、从几点开始、谁在处理。\n4. 15 分钟内回复客户，哪怕只能说「我们知道了，正在修」。\n\n第二天把经过写下来，不点名。",
				version: 6
			},
			{
				id: 3,
				title: "请假",
				text: "每人每年 15 天年假，法定节假日另算。\n\n请一两天，提前一天在群里说一声。请一周以上，提前一个月说，好安排人接手你的客户。\n\n没休完的最多留 5 天到第二年，3 月底前用掉。",
				version: 6
			},
			{
				id: 4,
				title: "报销",
				text: "买书、上课：每年 2000 元以内，不用审批。\n\n车票、酒店：先问小林。\n\n每月 25 号前把发票发给小林，钱和下个月工资一起到账。没有发票报不了。",
				version: 6
			}
		],
		asked: [{
			question: "我们周五能发版吗？",
			calls: [{
				tool: "mcp__wiki__search",
				input: { words: ["发版"] },
				result: "[{\"id\":1,\"title\":\"发版\",\"text\":\"周一到周四发版，下午 4 点前发完。\\n\\n周五不发。万一出了问题，周六没人修。\\n\\n只有一种例外：客户付不了钱，或者登录不了。这种情况哪天都马上修，改动先给两个人看过，其中一个人发完后再守一小时。\",\"version\":6}]"
			}, {
				tool: "mcp__wiki__pages",
				input: {},
				result: "[{\"id\":1,\"title\":\"发版\",\"text\":\"周一到周四发版，下午 4 点前发完。\\n\\n周五不发。万一出了问题，周六没人修。\\n\\n只有一种例外：客户付不了钱，或者登录不了。这种情况哪天都马上修，改动先给两个人看过，其中一个人发完后再守一小时。\",\"version\":6},{\"id\":2,\"title\":\"网站挂了\",\"text\":\"1. 先看云服务商的状态页。红的就是他们的问题，直接做第 3 步。\\n2. 绿的就退回上一版，原因以后再查。\\n3. 在「求助」群里写一句：什么坏了、从几点开始、谁在处理。\\n4. 15 分钟内回复客户，哪怕只能说「我们知道了，正在修」。\\n\\n第二天把经过写下来，不点名。\",\"version\":6},{\"id\":3,\"title\":\"请假\",\"text\":\"每人每年 15 天年假，法定节假日另算。\\n\\n请一两天，提前一天在群里说一声。请一周以上，提前一个月说，好安排人接手你的客户。\\n\\n没休完的最多留 5 天到第二年，3 月底前用掉。\",\"version\":6},{\"id\":4,\"title\":\"报销\",\"text\":\"买书、上课：每年 2000 元以内，不用审批。\\n\\n车票、酒店：先问小林。\\n\\n每月 25 号前把发票发给小林，钱和下个月工资一起到账。没有发票报不了。\",\"version\":6}]"
			}],
			answer: "周五不发版，因为万一出了问题，周六没人修；平时是周一到周四下午 4 点前发完。唯一例外是客户付不了钱或登录不了，这时马上修，改动先给两个人看过，其中一人发完后再守一小时。[发版](#1)"
		}, {
			question: "我买了本 80 块的书，怎么报销？",
			calls: [{
				tool: "mcp__wiki__search",
				input: { words: ["报销"] },
				result: "[{\"id\":4,\"title\":\"报销\",\"text\":\"买书、上课：每年 2000 元以内，不用审批。\\n\\n车票、酒店：先问小林。\\n\\n每月 25 号前把发票发给小林，钱和下个月工资一起到账。没有发票报不了。\",\"version\":5}]"
			}],
			answer: "买书每年 2000 元以内不用审批，所以这本 80 块的书（假设今年额度还没用完）可以直接报。请在每月 25 号前把发票发给小林，钱会和下个月工资一起到账；没有发票报不了。\n\n[报销](#4)"
		}]
	}
}, At = {
	en: {
		ask: "Ask Claude Code",
		via: "over MCP",
		none: "Nothing found",
		comma: ", ",
		running: "Calling tool…"
	},
	zh: {
		ask: "问 Claude Code",
		via: "经 MCP",
		none: "没找到",
		comma: "、",
		running: "调用工具中…"
	}
}, $ = () => typeof matchMedia == "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;
function jt({ lang: e }) {
	let { pages: t, asked: n } = kt[e], [r, i] = H({
		page: null,
		asked: n[0]
	}), [a] = H(() => /* @__PURE__ */ new Set()), o = (e) => i({ page: e });
	return /* @__PURE__ */ Q(xt, {
		className: "h-full",
		pages: t,
		open: r.page,
		onOpen: o,
		words: Ot[e],
		more: /* @__PURE__ */ Q(Ct, {
			title: At[e].ask,
			children: n.map((e) => /* @__PURE__ */ Q(wt, {
				current: e === r.asked,
				onClick: () => i({
					page: null,
					asked: e
				}),
				children: /* @__PURE__ */ Q("span", { children: e.question.split(/(?<=，)/).map((e) => /* @__PURE__ */ Q("span", {
					className: "inline-block",
					children: e
				}, e)) })
			}, e.question))
		}),
		children: r.asked && /* @__PURE__ */ Q(Mt, {
			asked: r.asked,
			seen: a,
			lang: e,
			onOpen: o
		}, r.asked.question)
	});
}
function Mt({ asked: e, seen: t, lang: n, onOpen: r }) {
	let i = At[n], [, a, o, s] = e.answer.match(/^(.*?)\s*\[(.+)\]\(#(\d+)\)$/s), c = e.calls.length * 2, l = t.has(e) || $(), [u, d] = H(l ? c : 0), [f, p] = H(l ? a.length : 0), m = ve(null);
	_e(() => {
		let e = m.current?.parentElement;
		e && !l && (u > 0 || f > 0) && (e.scrollTop = e.scrollHeight);
	}, [
		u,
		f,
		l
	]), _e(() => {
		if (u < c) {
			if ($()) {
				d(c), p(a.length), t.add(e);
				return;
			}
			let n = u === 0 ? 180 : u % 2 == 1 ? 420 : 140, r = setTimeout(() => d(u + 1), n);
			return () => clearTimeout(r);
		}
		if (f < a.length) {
			if ($()) {
				p(a.length), t.add(e);
				return;
			}
			let r = n === "zh" ? 2 : 4, i = setTimeout(() => p(Math.min(a.length, f + r)), f === 0 ? 140 : 18);
			return () => clearTimeout(i);
		}
		t.add(e);
	}, [
		u,
		f,
		c,
		a.length,
		n,
		e,
		t
	]);
	let h = u >= c && f > 0 && f < a.length, g = u >= c && f >= a.length;
	return /* @__PURE__ */ Q("div", {
		ref: m,
		className: "flex flex-col gap-2.5 sm:gap-3.5",
		children: [
			/* @__PURE__ */ Q("p", {
				className: "text-xs text-muted-foreground sm:text-sm",
				children: [
					/* @__PURE__ */ Q("b", {
						className: "font-medium text-foreground",
						children: "Claude Code"
					}),
					" ",
					i.via
				]
			}),
			/* @__PURE__ */ Q("p", {
				className: "rounded-md bg-muted px-3 py-2 text-sm text-pretty sm:py-2.5 sm:text-base",
				children: e.question
			}),
			e.calls.slice(0, Math.ceil(u / 2)).map((e, t) => {
				let n = JSON.parse(e.result).map((e) => e.title).join(i.comma) || i.none, r = u >= t * 2 + 2;
				return /* @__PURE__ */ Q("details", {
					className: "group font-mono text-xs sm:text-sm",
					"data-tool-state": r ? "done" : "running",
					children: [/* @__PURE__ */ Q("summary", {
						className: "flex min-h-11 cursor-pointer list-none items-start gap-2 rounded-md px-1.5 py-1.5 -mx-1.5 transition-colors hover:bg-accent/60 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
						children: [r ? /* @__PURE__ */ Q(ht, {
							className: "mt-0.5 h-4 w-4 shrink-0 text-muted-foreground transition-transform duration-150 group-open:rotate-90",
							strokeWidth: 2,
							"aria-hidden": "true"
						}) : /* @__PURE__ */ Q(yt, {
							className: "mt-0.5 h-4 w-4 shrink-0 animate-spin text-ring",
							"aria-hidden": "true"
						}), /* @__PURE__ */ Q("span", {
							className: "min-w-0 flex-1",
							children: [/* @__PURE__ */ Q("span", {
								className: "inline-flex flex-wrap items-center",
								children: [
									/* @__PURE__ */ Q("b", {
										className: "font-medium text-ring",
										children: e.tool.replace("mcp__wiki__", "")
									}),
									/* @__PURE__ */ Q("span", { children: [
										"(",
										Object.entries(e.input).map(([e, t]) => `${e}: ${JSON.stringify(t)}`).join(", "),
										")"
									] }),
									r && /* @__PURE__ */ Q(pt, {
										className: "ml-1.5 inline h-3.5 w-3.5 text-ring",
										strokeWidth: 2.5,
										"aria-hidden": "true"
									})
								]
							}), /* @__PURE__ */ Q("span", {
								className: "block text-muted-foreground",
								children: r ? n : i.running
							})]
						})]
					}), r && /* @__PURE__ */ Q("p", {
						className: "mt-1 ml-6 rounded-sm bg-muted/60 p-2 text-xs text-muted-foreground wrap-anywhere whitespace-pre-wrap",
						children: e.result
					})]
				}, t);
			}),
			/* @__PURE__ */ Q("div", {
				role: "status",
				children: [f > 0 && /* @__PURE__ */ Q("p", {
					className: "text-sm leading-relaxed text-pretty whitespace-pre-line sm:text-base",
					"data-streaming": h || void 0,
					children: [a.slice(0, f), h && /* @__PURE__ */ Q("span", {
						className: "ml-0.5 inline-block h-[1em] w-[2px] align-[-0.15em] bg-current animate-pulse",
						"aria-hidden": "true"
					})]
				}), g && /* @__PURE__ */ Q(Dt, {
					variant: "outline",
					className: "mt-2.5 h-11 transition-transform active:scale-[0.98] sm:mt-3",
					onClick: () => r(Number(s)),
					children: [/* @__PURE__ */ Q(_t, {
						className: "h-4 w-4 shrink-0",
						strokeWidth: 2,
						"aria-hidden": "true"
					}), o]
				})]
			})
		]
	});
}
function Nt(e, t) {
	oe(/* @__PURE__ */ Q(jt, { lang: t }), e);
}
export { Nt as mount };
