package org.matsim.project.madrid.peatonal;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.utils.collections.QuadTree;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Grafo peatonal P en memoria: los enlaces de la red de MATSim que admiten el modo walk, en vectores compactos.
 *
 * El tiempo de un enlace es longitud / freespeed: la velocidad de marcha, las penalizaciones de escaleras y ascensores
 * y la espera media de los cruces ya vienen dentro de la freespeed que escribe el constructor de P. No hay congestion
 * entre peatones.
 *
 * Atributos del enlace que se leen (los escribe el constructor de P; si faltan, el enlace es abierto y sin espera):
 *  - p_estado = "restringida": enlace «solo destino» o enlace abierto que solo se alcanza a traves de ellos;
 *  - p_estado = "trozo": trozo de P sin union con la red principal (no recibe actividades ni paradas);
 *  - demora_cruce_s: espera media de los cruces del enlace, ya incluida en la freespeed (se guarda para informar).
 *
 * Regla «solo destino»: un camino valido es [restringidos]* [abiertos]* [restringidos]*. Se sale de un recinto, se anda
 * por la red abierta y se entra en otro; una vez dentro del segundo no se vuelve a la red abierta. Un recinto con dos
 * puertas no sirve de atajo. Se resuelve con un Dijkstra en tres capas por nodo (0 = salida, 1 = red abierta,
 * 2 = llegada): enlace abierto 0 -> 1 y 1 -> 1; enlace restringido 0 -> 0, 1 -> 2 y 2 -> 2. La regla es simetrica, asi
 * que el arbol inverso usa las mismas transiciones.
 *
 * El grafo es de solo lectura y se comparte entre hilos; cada hilo usa su propio {@link Trabajo}.
 */
public final class GrafoP {

	public static final String MODO = "walk";
	public static final String ATR_ESTADO = "p_estado";
	public static final String RESTRINGIDA = "restringida";
	public static final String TROZO = "trozo";
	public static final String ATR_DEMORA = "demora_cruce_s";
	/** capas en las que puede acabar un camino cuyo ultimo enlace es abierto, y cualquiera */
	static final int CAPAS_ABIERTO = 0b011;
	static final int CAPAS_TODAS = 0b111;

	final int n;
	final int m;
	final Node[] nodo;
	final Link[] enlace;
	final int[] desde;
	final int[] hasta;
	final double[] tiempo;
	final double[] largo;
	/** espera media de los cruces del enlace, en s (ya incluida en `tiempo`) */
	final double[] demora;
	/** enlace «solo destino» o abierto detras de uno */
	final boolean[] restr;
	/** enlace de un trozo sin union con la red principal */
	final boolean[] trozo;
	/** enlace del mismo tramo en sentido contrario, o -1 */
	final int[] opuesto;
	/** componente conexa (sin sentido) de cada nodo */
	final int[] comp;
	final int restringidos;
	final int enTrozos;
	private final int[] offF;
	private final int[] arcoF;
	private final int[] offB;
	private final int[] arcoB;
	private final Map<Id<Link>, Integer> indiceEnlace;
	private final QuadTree<Integer> nodosXY;
	private final ThreadLocal<Trabajo[]> porHilo = ThreadLocal.withInitial(() -> new Trabajo[2]);

	public GrafoP(Network red) {
		this(red, 1.0);
	}

	/** escalaTiempo multiplica el tiempo de todos los enlaces de P (sensibilidad de la velocidad de marcha) */
	public GrafoP(Network red, double escalaTiempo) {
		Map<Id<Node>, Integer> indiceNodo = new HashMap<>();
		List<Link> ls = new ArrayList<>();
		List<Node> ns = new ArrayList<>();
		double x0 = Double.MAX_VALUE;
		double y0 = Double.MAX_VALUE;
		double x1 = -Double.MAX_VALUE;
		double y1 = -Double.MAX_VALUE;
		for (Link l : red.getLinks().values()) {
			if (!l.getAllowedModes().contains(MODO)) {
				continue;
			}
			ls.add(l);
			for (Node k : new Node[]{l.getFromNode(), l.getToNode()}) {
				if (!indiceNodo.containsKey(k.getId())) {
					indiceNodo.put(k.getId(), ns.size());
					ns.add(k);
					x0 = Math.min(x0, k.getCoord().getX());
					y0 = Math.min(y0, k.getCoord().getY());
					x1 = Math.max(x1, k.getCoord().getX());
					y1 = Math.max(y1, k.getCoord().getY());
				}
			}
		}
		this.n = ns.size();
		this.m = ls.size();
		this.nodo = ns.toArray(new Node[0]);
		this.enlace = ls.toArray(new Link[0]);
		this.desde = new int[m];
		this.hasta = new int[m];
		this.tiempo = new double[m];
		this.largo = new double[m];
		this.demora = new double[m];
		this.restr = new boolean[m];
		this.trozo = new boolean[m];
		this.opuesto = new int[m];
		this.indiceEnlace = new HashMap<>(m * 2);
		int[] gF = new int[n + 1];
		int[] gB = new int[n + 1];
		int nr = 0;
		int nt = 0;
		for (int e = 0; e < m; e++) {
			Link l = enlace[e];
			desde[e] = indiceNodo.get(l.getFromNode().getId());
			hasta[e] = indiceNodo.get(l.getToNode().getId());
			largo[e] = l.getLength();
			tiempo[e] = escalaTiempo * l.getLength() / l.getFreespeed();
			Object est = l.getAttributes().getAttribute(ATR_ESTADO);
			restr[e] = RESTRINGIDA.equals(est);
			trozo[e] = TROZO.equals(est);
			Object dem = l.getAttributes().getAttribute(ATR_DEMORA);
			demora[e] = dem instanceof Number d ? d.doubleValue() : 0.0;
			nr += restr[e] ? 1 : 0;
			nt += trozo[e] ? 1 : 0;
			indiceEnlace.put(l.getId(), e);
			gF[desde[e] + 1]++;
			gB[hasta[e] + 1]++;
		}
		this.restringidos = nr;
		this.enTrozos = nt;
		for (int i = 0; i < n; i++) {
			gF[i + 1] += gF[i];
			gB[i + 1] += gB[i];
		}
		this.offF = gF;
		this.offB = gB;
		this.arcoF = new int[m];
		this.arcoB = new int[m];
		int[] pf = new int[n];
		int[] pb = new int[n];
		for (int e = 0; e < m; e++) {
			arcoF[offF[desde[e]] + pf[desde[e]]++] = e;
			arcoB[offB[hasta[e]] + pb[hasta[e]]++] = e;
		}
		for (int e = 0; e < m; e++) {
			String id = enlace[e].getId().toString();
			Integer o = null;
			if (id.endsWith("_f")) {
				o = indiceEnlace.get(Id.createLinkId(id.substring(0, id.length() - 2) + "_b"));
			} else if (id.endsWith("_b")) {
				o = indiceEnlace.get(Id.createLinkId(id.substring(0, id.length() - 2) + "_f"));
			}
			if (o == null) {
				for (int k = offF[hasta[e]]; k < offF[hasta[e] + 1]; k++) {
					int c = arcoF[k];
					if (hasta[c] == desde[e] && Math.abs(largo[c] - largo[e]) < 0.01) {
						o = c;
						break;
					}
				}
			}
			opuesto[e] = (o != null && desde[o] == hasta[e] && hasta[o] == desde[e]) ? o : -1;
		}
		// componentes (sin sentido): filtro rapido de pares sin camino
		int[] padre = new int[n];
		for (int i = 0; i < n; i++) {
			padre[i] = i;
		}
		for (int e = 0; e < m; e++) {
			int a = raizDe(padre, desde[e]);
			int b = raizDe(padre, hasta[e]);
			if (a != b) {
				padre[a] = b;
			}
		}
		this.comp = new int[n];
		for (int i = 0; i < n; i++) {
			comp[i] = raizDe(padre, i);
		}
		// para enganchar por cercania solo valen los nodos con algun enlace de la red principal (no de un trozo)
		boolean[] principal = new boolean[n];
		for (int e = 0; e < m; e++) {
			if (!trozo[e]) {
				principal[desde[e]] = true;
				principal[hasta[e]] = true;
			}
		}
		this.nodosXY = new QuadTree<>(x0 - 1, y0 - 1, x1 + 1, y1 + 1);
		for (int i = 0; i < n; i++) {
			if (principal[i]) {
				nodosXY.put(nodo[i].getCoord().getX(), nodo[i].getCoord().getY(), i);
			}
		}
	}

	private static int raizDe(int[] padre, int i) {
		while (padre[i] != i) {
			padre[i] = padre[padre[i]];
			i = padre[i];
		}
		return i;
	}

	public int nodos() {
		return n;
	}

	public int enlaces() {
		return m;
	}

	public int enlacesRestringidos() {
		return restringidos;
	}

	public int enlacesEnTrozos() {
		return enTrozos;
	}

	/** indice del enlace de P, o -1 si el id no es de un enlace con modo walk */
	public int indice(Id<Link> id) {
		Integer e = id == null ? null : indiceEnlace.get(id);
		return e == null ? -1 : e;
	}

	/** capa en la que se esta despues de andar por el enlace e desde el principio del camino */
	int capaTras(int e) {
		return restr[e] ? 0 : 1;
	}

	/** capas en las que se puede llegar al nodo inicial del enlace e para acabar el camino andando por el */
	int capasAntesDe(int e) {
		return restr[e] ? CAPAS_TODAS : CAPAS_ABIERTO;
	}

	/** enlace de la red principal de P mas cercano a una coordenada: el nodo mas cercano y, de sus enlaces, el de cuerda mas proxima */
	public int masCercano(Coord c) {
		Integer i = nodosXY.size() == 0 ? null : nodosXY.getClosest(c.getX(), c.getY());
		if (i == null) {
			return -1;
		}
		int mejor = -1;
		double dm = Double.MAX_VALUE;
		for (int k = offF[i]; k < offF[i + 1]; k++) {
			double d = trozo[arcoF[k]] ? Double.MAX_VALUE : distanciaACuerda(arcoF[k], c)[1];
			if (d < dm) {
				dm = d;
				mejor = arcoF[k];
			}
		}
		for (int k = offB[i]; k < offB[i + 1]; k++) {
			double d = trozo[arcoB[k]] ? Double.MAX_VALUE : distanciaACuerda(arcoB[k], c)[1];
			if (d < dm) {
				dm = d;
				mejor = arcoB[k];
			}
		}
		return mejor;
	}

	/** [fraccion en 0..1 a lo largo de la cuerda del enlace, distancia en m del punto a la cuerda] */
	public double[] distanciaACuerda(int e, Coord c) {
		Coord a = nodo[desde[e]].getCoord();
		Coord b = nodo[hasta[e]].getCoord();
		double dx = b.getX() - a.getX();
		double dy = b.getY() - a.getY();
		double l2 = dx * dx + dy * dy;
		double t = l2 < 1e-9 ? 0.0 : ((c.getX() - a.getX()) * dx + (c.getY() - a.getY()) * dy) / l2;
		t = Math.max(0.0, Math.min(1.0, t));
		double px = a.getX() + t * dx;
		double py = a.getY() + t * dy;
		return new double[]{t, Math.hypot(c.getX() - px, c.getY() - py)};
	}

	/** espacio de trabajo del hilo: [0] arbol directo, [1] arbol inverso */
	Trabajo trabajo(boolean inverso) {
		Trabajo[] t = porHilo.get();
		int k = inverso ? 1 : 0;
		if (t[k] == null) {
			t[k] = new Trabajo(inverso);
		}
		return t[k];
	}

	/**
	 * Dijkstra con limite de tiempo sobre el grafo directo o el inverso, con la regla «solo destino». El estado es
	 * 3 * nodo + capa. Guarda el ultimo arbol calculado.
	 */
	final class Trabajo {
		final boolean inverso;
		final double[] dist = new double[3 * n];
		/** enlace por el que se llego al estado, o -1 en una fuente */
		final int[] pred = new int[3 * n];
		/** estado anterior, o -1 en una fuente */
		final int[] predEstado = new int[3 * n];
		final int[] sello = new int[3 * n];
		int marca = 0;
		double limite = -1;
		/** clave del arbol guardado: enlace y fraccion del punto de partida (o de llegada, si es inverso) */
		long clave = Long.MIN_VALUE;
		private double[] hk = new double[4096];
		private int[] hn = new int[4096];
		private int hs = 0;

		Trabajo(boolean inverso) {
			this.inverso = inverso;
		}

		void iniciar() {
			marca++;
			hs = 0;
			limite = -1;
			clave = Long.MIN_VALUE;
		}

		/** fuente en el nodo nd, en la capa dada, con tiempo inicial t */
		void fuente(int nd, int capa, double t) {
			int s = 3 * nd + capa;
			if (sello[s] != marca || t < dist[s]) {
				sello[s] = marca;
				dist[s] = t;
				pred[s] = -1;
				predEstado[s] = -1;
				empuja(t, s);
			}
		}

		/** calcula hasta `lim` segundos; si se dan metas (nodo y capas validas), para cuando todas estan asentadas */
		void correr(double lim, int meta1, int capas1, int meta2, int capas2) {
			boolean falta1 = meta1 >= 0;
			boolean falta2 = meta2 >= 0;
			boolean conMetas = falta1 || falta2;
			int[] off = inverso ? offB : offF;
			int[] arco = inverso ? arcoB : arcoF;
			while (hs > 0) {
				double d = hk[0];
				int s = hn[0];
				saca();
				if (d > dist[s]) {
					continue;
				}
				if (d > lim) {
					break;
				}
				int u = s / 3;
				int c = s - 3 * u;
				if (conMetas) {
					if (falta1 && u == meta1 && ((capas1 >> c) & 1) == 1) {
						falta1 = false;
					}
					if (falta2 && u == meta2 && ((capas2 >> c) & 1) == 1) {
						falta2 = false;
					}
					if (!falta1 && !falta2) {
						// el arbol queda incompleto: solo vale para estas metas
						limite = d;
						return;
					}
				}
				for (int k = off[u]; k < off[u + 1]; k++) {
					int e = arco[k];
					int c2;
					if (restr[e]) {
						c2 = c == 0 ? 0 : 2;
					} else if (c == 2) {
						continue;
					} else {
						c2 = 1;
					}
					int v = 3 * (inverso ? desde[e] : hasta[e]) + c2;
					double nd = d + tiempo[e];
					if (sello[v] != marca || nd < dist[v]) {
						sello[v] = marca;
						dist[v] = nd;
						pred[v] = e;
						predEstado[v] = s;
						empuja(nd, v);
					}
				}
			}
			limite = lim;
		}

		/** estado asentado mas rapido del nodo entre las capas de la mascara, o -1 */
		int mejor(int nd, int capas) {
			int r = -1;
			for (int c = 0; c < 3; c++) {
				int s = 3 * nd + c;
				if (((capas >> c) & 1) == 1 && sello[s] == marca && dist[s] <= limite && (r < 0 || dist[s] < dist[r])) {
					r = s;
				}
			}
			return r;
		}

		/** enlaces desde la fuente hasta el estado (arbol directo) o desde el estado hasta la fuente (arbol inverso), en orden de marcha */
		List<Link> camino(int estado) {
			List<Link> r = new ArrayList<>();
			int s = estado;
			while (pred[s] >= 0) {
				r.add(enlace[pred[s]]);
				s = predEstado[s];
			}
			if (!inverso) {
				Collections.reverse(r);
			}
			return r;
		}

		/** nodo fuente del que cuelga el estado */
		int raiz(int estado) {
			int s = estado;
			while (pred[s] >= 0) {
				s = predEstado[s];
			}
			return s / 3;
		}

		private void empuja(double k, int nd) {
			if (hs == hk.length) {
				hk = java.util.Arrays.copyOf(hk, hs * 2);
				hn = java.util.Arrays.copyOf(hn, hs * 2);
			}
			int i = hs++;
			while (i > 0) {
				int p = (i - 1) >> 1;
				if (hk[p] <= k) {
					break;
				}
				hk[i] = hk[p];
				hn[i] = hn[p];
				i = p;
			}
			hk[i] = k;
			hn[i] = nd;
		}

		private void saca() {
			hs--;
			if (hs == 0) {
				return;
			}
			double k = hk[hs];
			int nd = hn[hs];
			int i = 0;
			while (true) {
				int c = 2 * i + 1;
				if (c >= hs) {
					break;
				}
				if (c + 1 < hs && hk[c + 1] < hk[c]) {
					c++;
				}
				if (hk[c] >= k) {
					break;
				}
				hk[i] = hk[c];
				hn[i] = hn[c];
				i = c;
			}
			hk[i] = k;
			hn[i] = nd;
		}
	}
}
