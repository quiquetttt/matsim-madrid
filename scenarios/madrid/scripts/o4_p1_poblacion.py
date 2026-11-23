"""Ola 4, poblacion ARTIFICIAL de la ejecucion final sobre V v5.2 (demostracion_sintetica; no es demanda de 2026 ni calibracion).

Adaptacion de 06_Experimentos/V_matsim_verificacion_20261105/scripts/e6_poblacion_edm.py (que no se modifica). Cambios:
  - lee V v5.2 (GeoPackage, solo lectura) en vez de V v2; la componente principal con giros se calcula aqui;
  - la matriz agregada de la EDM2018 va a una cache FUERA de la boveda (LOCAL/cache); a la boveda solo van agregados;
  - el tamano es un parametro (fraccion de los viajes de la EDM) y no un numero fijo por modo;
  - los viajeros de autobus son pasajeros (modo pt sobre el horario real), no vehiculos de prueba;
  - la precomprobacion de rutas la hace o4.Precomprobar (router corregido del ultimo giro), sin guardar las rutas.

Reglas de colocacion (las del 05-11): la actividad va a un enlace DENTRO de su zona ZT1259, que admite el modo con permiso «si»
(no «solo destino» ni penalizado), de la capa base, en la componente fuerte principal con giros de ese modo, que no es autopista,
autovia ni ramal (solo residential, living_street, unclassified, tertiary, secondary), ni puente, tunel o nivel distinto, que no
cruza el limite, no toca un nodo de barrera, mide >= 20 m y no es el ultimo enlace de una secuencia prohibida ni (desde la v2 de
los candidatos) un enlace intermedio de una secuencia de varios enlaces. NUNCA el enlace mas
cercano: un viaje sin candidato se descarta y se cuenta.

Fases:
  matriz                      EDM2018 -> matriz agregada (modo, zona origen, zona destino, hora, motivo, peso) en LOCAL/cache
  candidatos                  enlaces validos por zona y modo sobre V v5.2 -> LOCAL/cache/candidatos.pkl + informe
  sorteo NOMBRE FRACCION SEM  tours artificiales -> consultas para la precomprobacion (LOCAL/poblacion/NOMBRE)
  plan NOMBRE [FRAC_VAO]      con el resultado de la precomprobacion escribe plans_NOMBRE.xml.gz (y la variante VAO con car_vao)
"""
import collections
import gzip
import pickle
import random
import sys
from pathlib import Path
from xml.sax.saxutils import escape

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / "03_Datos/analisis/mapa_gis_madrid/resultados/2026-11-21_V_v5_2/scripts"))
from o4_comun import *

GPKG = OUT / "V_v5_2_20261121.gpkg"
ZT1259 = ROOT / "03_Datos/analisis/esqueleto_madrid/evidencias/2026-09-17/ZT1259_geometria_25830.json"
EDM_VIAJES = ROOT / "03_Datos/raw_data/encuesta_2018/EDM2018VIAJES.xlsx"
CACHE = LOCAL / "cache"
POBL = LOCAL / "poblacion"
INF = EXPF / "informes"
MODOS_EDM = {
    "car": {11, 12, 13},          # coche conductor: particular, empresa, alquiler sin conductor
    "motorcycle": {17, 18, 19},   # moto y ciclomotor (el libro no separa conductor y pasajero)
    "bus": {2, 3, 6},             # viajeros de autobus: aqui son PASAJEROS del horario real (modo pt)
}
EXCLUIDOS = {"pasajero_coche": {14, 15, 16}, "taxi": {10}}
CLASES_ACT = ("residential", "living_street", "unclassified", "tertiary", "secondary")
TIPO = {1: "h", 2: "w", 3: "w", 4: "e", 5: "s", 6: "o", 7: "o", 8: "o", 9: "o", 10: "o", 11: "h", 12: "o"}
DURACION = {"h": 3 * 3600, "w": 8 * 3600, "e": 6 * 3600, "s": 3600, "o": 2 * 3600}
MODOS_RED = ("car", "motorcycle", "bus")


def fase_matriz():
    import openpyxl
    cron = Cron()
    wb = openpyxl.load_workbook(EDM_VIAJES, read_only=True, data_only=True)
    ws = None
    for n in wb.sheetnames:
        h = wb[n]
        fila = next(h.iter_rows(min_row=1, max_row=1, values_only=True))
        if "VORIZT1259" in fila:
            ws, cab = h, list(fila)
            break
    assert ws is not None
    i = {k: cab.index(k) for k in ("VORIZT1259", "VDESZT1259", "VORIHORAINI", "VDES", "MODO_PRIORITARIO", "ELE_G_POND_ESC2")}
    mat, nreg, excl, filas = collections.Counter(), collections.Counter(), collections.Counter(), 0
    for r in ws.iter_rows(min_row=2, values_only=True):
        if r[i["MODO_PRIORITARIO"]] is None:
            continue
        filas += 1
        mo = int(r[i["MODO_PRIORITARIO"]])
        red = next((k for k, v in MODOS_EDM.items() if mo in v), None)
        if red is None:
            excl[next((k for k, v in EXCLUIDOS.items() if mo in v), "otros_modos")] += 1
            continue
        hora = int(r[i["VORIHORAINI"]]) // 100
        mat[(red, str(r[i["VORIZT1259"]]), str(r[i["VDESZT1259"]]), min(hora, 23), int(r[i["VDES"]]))] += float(r[i["ELE_G_POND_ESC2"]])
        nreg[red] += 1
    CACHE.mkdir(parents=True, exist_ok=True)
    M = pd.DataFrame([(*k, v) for k, v in mat.items()], columns=["red", "o", "d", "hora", "motivo", "peso"])
    M.to_pickle(CACHE / "edm_matriz.pkl")
    dump(INF / "p1_edm_lectura.json", dict(archivo=str(EDM_VIAJES.relative_to(ROOT)), sha256=sha256(EDM_VIAJES), viajes_leidos=filas, registros_por_modo_red=dict(nreg), excluidos_por_modo=dict(excl),
                                           celdas_matriz=len(mat), viajes_dia_ponderados_por_modo={k: round(float(v)) for k, v in M.groupby("red").peso.sum().items()},
                                           perfil_horario_ponderado_pct={m: {int(h): round(100 * float(p), 2) for h, p in (g.groupby("hora").peso.sum() / g.peso.sum()).items()} for m, g in M.groupby("red")},
                                           cache="matriz agregada en LOCAL/cache (fuera de la boveda, regenerable); aqui no se escribe ninguna fila ni identificador",
                                           modos_edm={k: sorted(v) for k, v in MODOS_EDM.items()}))
    cron(f"matriz: {len(mat)} celdas; viajes/dia {M.groupby('red').peso.sum().round().to_dict()}")


def scc_con_giros(E, G, modo):
    """Componente fuerte principal del grafo de enlaces del modo: arco a->b si b sale del nodo final de a y (a,b) no es una
    secuencia prohibida de dos enlaces. Las secuencias de tres o mas enlaces no quitan arcos (las cubre la precomprobacion)."""
    from scipy.sparse import coo_matrix
    from scipy.sparse.csgraph import connected_components
    m = E.modes.str.split(",").map(lambda s: modo in s).to_numpy()
    ids = E.link_id.to_numpy()[m]
    pos = {l: i for i, l in enumerate(ids)}
    frm, to = E.from_node.to_numpy()[m], E.to_node.to_numpy()[m]
    sal = collections.defaultdict(list)
    for i, n in enumerate(frm):
        sal[n].append(i)
    proh = set()
    for d, s in zip(G.desde[G.modo == modo], G.secuencia[G.modo == modo]):
        s = s.split(";")
        if len(s) == 1 and d in pos and s[0] in pos:
            proh.add((pos[d], pos[s[0]]))
    a, b = [], []
    for i, n in enumerate(to):
        for j in sal.get(n, ()):
            if (i, j) not in proh:
                a.append(i)
                b.append(j)
    n = len(ids)
    nc, lab = connected_components(coo_matrix((np.ones(len(a), dtype=np.int8), (a, b)), shape=(n, n)).tocsr(), directed=True, connection="strong")
    cnt = np.bincount(lab)
    princ = lab == cnt.argmax()
    return set(ids[princ]), dict(enlaces_del_modo=int(n), componentes_fuertes=int(nc), en_la_principal=int(princ.sum()), pct_en_la_principal=round(100 * float(princ.mean()), 3), arcos=len(a), giros_de_dos_enlaces_quitados=len(proh))


def fase_candidatos():
    import shapely
    cron = Cron()
    c = con_ro(GPKG)
    E = pd.read_sql_query("select link_id, from_node, to_node, modes, car, motorcycle, bus, capa, origen_v3, highway_effective, bridge, tunnel, layer, cruza_limite, length_m, penal_car_s, penal_motorcycle_s, penal_bus_s, geom "
                          "from v_enlaces where en_red_matsim=1 order by fid", c)
    G = pd.read_sql_query("select modo, desde, secuencia from v_giros where escenario='base'", c) if "escenario" in [r[1] for r in c.execute("pragma table_info(v_giros)")] else pd.read_sql_query("select modo, desde, secuencia from v_giros", c)
    esc = [r[0] for r in c.execute("select distinct escenario from v_giros")]
    barreras = set(r[0] for r in c.execute("select node_id from v_nodos where familia_control='barrera'"))
    z = json.loads(ZT1259.read_text(encoding="utf8"))
    cod, pol = [], []
    for f in z["features"]:
        cod.append(str(f["attributes"]["ZT1259"]))
        pol.append(shapely.Polygon(f["geometry"]["rings"][0], f["geometry"]["rings"][1:]))
    pol = np.array(pol)
    GE = shapely.from_wkb([gpkg_wkb(b) for b in E.geom])
    mid = shapely.line_interpolate_point(GE, 0.5, normalized=True)
    ip, iz = shapely.STRtree(pol).query(mid, predicate="within")
    zona = np.full(len(E), -1, dtype=np.int64)
    zona[ip] = iz
    xy = shapely.get_coordinates(mid)
    E["zona"], E["mx"], E["my"] = zona, xy[:, 0], xy[:, 1]
    cron(f"{len(E)} enlaces en la red; zonas {len(cod)}; escenarios de giros {esc}; nodos de barrera {len(barreras)}")
    base = (E.capa == "base") & E.highway_effective.isin(CLASES_ACT) & (E.bridge.fillna("") == "") & (E.tunnel.fillna("") == "") & (E["layer"].fillna("") == "") & (E.cruza_limite.fillna(0) == 0) & (E.length_m >= 20) \
        & ~E.from_node.isin(barreras) & ~E.to_node.isin(barreras) & (E.zona >= 0)
    cand, res = {}, {}
    embudo = {}
    for m in ("car", "motorcycle"):
        princ, info = scc_con_giros(E, G, m)
        ult = set(s.split(";")[-1] for s in G.secuencia[G.modo == m])
        pasos = collections.OrderedDict()
        k = E.modes.str.split(",").map(lambda s: m in s)
        pasos["con el modo en la red"] = int(k.sum())
        k &= (E[m] == "si") & (E[f"penal_{m}_s"].fillna(0) == 0)
        pasos["permiso si, sin penalizacion (no solo destino)"] = int(k.sum())
        k &= E.link_id.isin(princ)
        pasos["en la componente fuerte principal con giros"] = int(k.sum())
        k &= E.capa == "base"
        pasos["capa base"] = int(k.sum())
        k &= E.highway_effective.isin(CLASES_ACT)
        pasos["clase de calle (sin autopista, autovia, ramal, primaria ni servicio)"] = int(k.sum())
        k &= (E.bridge.fillna("") == "") & (E.tunnel.fillna("") == "") & (E["layer"].fillna("") == "")
        pasos["sin puente, tunel ni nivel"] = int(k.sum())
        k &= (E.cruza_limite.fillna(0) == 0) & (E.zona >= 0)
        pasos["dentro de una zona y sin cruzar el limite"] = int(k.sum())
        k &= ~E.from_node.isin(barreras) & ~E.to_node.isin(barreras)
        pasos["sin tocar un nodo de barrera"] = int(k.sum())
        k &= E.length_m >= 20
        pasos["de 20 m o mas"] = int(k.sum())
        k &= ~E.link_id.isin(ult)
        pasos["sin ser el final de una secuencia prohibida"] = int(k.sum())
        # v2 (21-11-2026, tras T10): tampoco un enlace intermedio de una secuencia de varios enlaces. Si un viaje termina en uno, el viaje
        # siguiente del mismo vehiculo puede completar la secuencia entre los dos viajes: la guardia de QSim, que guarda el historial del
        # vehiculo, lo aborta (4 casos en T10), aunque cada viaje por separado es legal
        inter = set(x for s_ in G.secuencia[G.modo == m] for x in s_.split(";")[:-1])
        k &= ~E.link_id.isin(inter)
        pasos["sin ser enlace intermedio de una secuencia prohibida de varios enlaces"] = int(k.sum())
        assert int((k & ~base).sum()) == 0
        s = E[k]
        g = {}
        for zi, sub in s.groupby("zona"):
            g[cod[zi]] = (sub.link_id.to_numpy(), sub.length_m.to_numpy() / sub.length_m.sum(), sub.mx.to_numpy(), sub.my.to_numpy())
        cand[m] = g
        res[m] = dict(componente_con_giros=info, zonas_con_candidato=len(g), zonas_total=len(cod), enlaces_candidatos=int(len(s)), km_candidatos=round(float(s.length_m.sum()) / 1000, 1), por_clase=s.highway_effective.value_counts().to_dict())
        embudo[m] = pasos
        cron(f"{m}: {len(s)} candidatos en {len(g)} zonas; componente {info}")
    cand["bus"] = cand["car"]        # el pasajero de autobus no conduce: su actividad va a un enlace valido de coche de su zona (solo cuenta la coordenada)
    CACHE.mkdir(parents=True, exist_ok=True)
    with open(CACHE / "candidatos.pkl", "wb") as f:
        pickle.dump(cand, f, protocol=5)
    dump(INF / "p1_candidatos.json", dict(fecha=FECHA, red="V v5.2 (gpkg " + sha256(GPKG)[:8] + "...)", clases_actividad=CLASES_ACT, por_modo=res, embudo=embudo,
                                          pasajeros_de_autobus="usan los candidatos de coche de su zona (solo cuenta la coordenada; el acceso a la parada es a pie teletransportado)",
                                          limite="las secuencias prohibidas de tres o mas enlaces no entran en el calculo de la componente; las cubre la precomprobacion de rutas"))


def fase_sorteo(nombre, fraccion, sem):
    cron = Cron()
    rng = random.Random(sem)
    np.random.seed(sem % (2**32 - 1))
    M = pd.read_pickle(CACHE / "edm_matriz.pkl")
    cand = pickle.load(open(CACHE / "candidatos.pkl", "rb"))
    filas, res = [], {}
    for m in MODOS_RED:
        sub = M[M.red == m].reset_index(drop=True)
        total = float(sub.peso.sum())
        objetivo = int(round(fraccion * total / 2))          # un tour = dos viajes (ida y vuelta)
        extra = int(objetivo * 1.25) + 50                    # sobremuestreo para compensar descartes; se recorta despues
        ix = np.random.choice(len(sub), size=extra, p=sub.peso.to_numpy() / total, replace=True)
        cnt = collections.Counter()
        o_, d_, h_, mo_ = sub.o.to_numpy(), sub.d.to_numpy(), sub.hora.to_numpy(), sub.motivo.to_numpy()
        for k, i in enumerate(ix):
            go, gd = cand[m].get(o_[i]), cand[m].get(d_[i])
            if go is None or gd is None:
                cnt["zona_sin_candidato_o_exterior"] += 1
                continue
            lo = np.random.choice(len(go[0]), p=go[1])
            ld = np.random.choice(len(gd[0]), p=gd[1])
            if go[0][lo] == gd[0][ld]:
                cnt["mismo_enlace"] += 1
                continue
            hora = int(h_[i])
            if hora < 4:
                hora += 24
            ini = hora * 3600 + rng.randint(0, 3599)
            tipo = TIPO.get(int(mo_[i]), "o")
            dur = DURACION[tipo] + rng.randint(-1800, 1800)
            filas.append((f"a_{m[:3]}_{k:07d}", m, go[0][lo], gd[0][ld], round(float(go[2][lo]), 2), round(float(go[3][lo]), 2), round(float(gd[2][ld]), 2), round(float(gd[3][ld]), 2), ini, tipo, dur))
            cnt["candidato"] += 1
        res[m] = dict(viajes_dia_edm=round(total), tours_objetivo=objetivo, sorteos=extra, **cnt)
        cron(f"{m}: objetivo {objetivo} tours; {dict(cnt)}")
    F = pd.DataFrame(filas, columns=["agente", "modo", "desde", "hasta", "xo", "yo", "xd", "yd", "hora_s", "tipo", "dur_s"])
    d = POBL / nombre
    d.mkdir(parents=True, exist_ok=True)
    F.to_pickle(d / "candidatos.pkl")
    V = F[F.modo != "bus"]            # los pasajeros no conducen: no necesitan ruta por V
    q = pd.concat([pd.DataFrame({"caso": V.agente + "|i", "modo": V.modo, "desde": V.desde, "hasta": V.hasta, "hora_s": V.hora_s}),
                   pd.DataFrame({"caso": V.agente + "|v", "modo": V.modo, "desde": V.hasta, "hasta": V.desde, "hora_s": V.hora_s + V.dur_s})])
    q.to_csv(d / "consultas.tsv", sep="\t", index=False)
    dump(d / "sorteo.json", dict(nombre=nombre, fraccion=fraccion, semilla=sem, por_modo=res, consultas=len(q)))
    print(json.dumps(res, ensure_ascii=False))


def hms(s):
    s = int(s)
    return f"{s // 3600:02d}:{(s % 3600) // 60:02d}:{s % 60:02d}"


def fase_plan(nombre, frac_vao=0.0):
    cron = Cron()
    d = POBL / nombre
    info = json.loads((d / "sorteo.json").read_text(encoding="utf8"))
    F = pd.read_pickle(d / "candidatos.pkl")
    R = pd.read_csv(d / "precomprobacion.tsv", sep="\t", keep_default_na=False)
    R["agente"] = R.caso.str.split("|").str[0]
    motivos = R[R.estado != "ruta"].estado.value_counts().to_dict()
    malos = set(R.agente[R.estado != "ruta"])
    sel = []
    for m in MODOS_RED:
        s = F[(F.modo == m) & ~F.agente.isin(malos)]
        sel.append(s.head(info["por_modo"][m]["tours_objetivo"]))
    P = pd.concat(sel).reset_index(drop=True)
    rng = random.Random(info["semilla"] + 1)
    es_vao = np.array([m == "car" and rng.random() < frac_vao for m in P.modo]) if frac_vao > 0 else np.zeros(len(P), bool)

    def escribir(p, con_vao):
        with gzip.open(p, "wt", encoding="utf8", compresslevel=6) as f:
            f.write('<?xml version="1.0" encoding="utf-8"?>\n<!DOCTYPE population SYSTEM "http://www.matsim.org/files/dtd/population_v6.dtd">\n<population>\n')
            f.write('<attributes><attribute name="demostracion_sintetica" class="java.lang.Boolean">true</attribute><attribute name="coordinateReferenceSystem" class="java.lang.String">EPSG:25830</attribute></attributes>\n')
            for r, v in zip(P.itertuples(index=False), es_vao):
                tipo = r.tipo if r.tipo != "h" else "o"
                modo = "pt" if r.modo == "bus" else ("car_vao" if (con_vao and v) else r.modo)
                leg = f'<leg mode="{modo}"/>' if modo == "pt" else f'<leg mode="{modo}"><attributes><attribute name="routingMode" class="java.lang.String">{modo}</attribute></attributes></leg>'
                f.write(f'<person id="{escape(r.agente)}"><plan selected="yes">\n<activity type="h" link="{r.desde}" x="{r.xo:.2f}" y="{r.yo:.2f}" end_time="{hms(r.hora_s)}"/>\n{leg}\n'
                        f'<activity type="{tipo}" link="{r.hasta}" x="{r.xd:.2f}" y="{r.yd:.2f}" max_dur="{hms(r.dur_s)}"/>\n{leg}\n<activity type="h" link="{r.desde}" x="{r.xo:.2f}" y="{r.yo:.2f}"/>\n</plan></person>\n')
            f.write("</population>\n")
    escribir(d / f"plans_{nombre}.xml.gz", False)
    if frac_vao > 0:
        escribir(d / f"plans_{nombre}_VAO.xml.gz", True)
    Rv = R[R.estado == "ruta"].copy()
    Rv["modo_a"] = Rv.caso.str.slice(2, 5)
    tt = pd.to_numeric(Rv.tt_s)
    di = pd.to_numeric(Rv.dist_m)
    ne = pd.to_numeric(Rv.n_enlaces)
    inf = dict(nombre=nombre, fecha=FECHA, fraccion_de_la_edm=info["fraccion"], semilla=info["semilla"], tours_por_modo=P.modo.value_counts().to_dict(), tours=int(len(P)), viajes=int(2 * len(P)),
               de_ellos_car_vao_en_la_variante_VAO=int(es_vao.sum()), fraccion_car_vao=frac_vao, sorteo=info["por_modo"], precomprobacion=dict(consultas=int(len(R)), por_estado=R.estado.value_counts().to_dict(),
               corregidas_por_el_ultimo_giro=int((R.corregida == "1").sum()) if "corregida" in R else None, tours_descartados_sin_ruta_legal=len(malos), motivos=motivos),
               ruta_a_velocidad_libre=dict(tiempo_medio_s=round(float(tt.mean()), 1), distancia_media_km=round(float(di.mean()) / 1000, 2), enlaces_por_viaje=round(float(ne.mean()), 1), enlaces_por_km=round(float(ne.sum() / di.sum() * 1000), 2)),
               distribucion_horaria_salida_pct={int(h): round(100 * n / len(P), 2) for h, n in (P.hora_s // 3600).value_counts().sort_index().items()}, tipos_destino=P.tipo.value_counts().to_dict(),
               advertencia="Plan artificial de un tour por agente (ida y vuelta); la EDM2018 solo informa la distribucion zona-zona-hora-motivo agregada. No representa demanda de 2026 ni calibra nada.",
               pasajeros="coche pasajero y taxi excluidos; la moto de la EDM no separa conductor y pasajero (sobreestima vehiculos); los viajeros de autobus son pasajeros (modo pt) sobre el horario real, con acceso a pie teletransportado",
               privacidad="sin filas ni identificadores de la EDM; la matriz agregada esta solo en la cache local fuera de la boveda", sha256={f.name: sha256(f) for f in sorted(d.glob("plans_*.xml.gz"))},
               archivos_locales=str(d))
    dump(INF / f"p1_poblacion_{nombre}.json", inf)
    cron(json.dumps({k: inf[k] for k in ("tours_por_modo", "viajes", "precomprobacion", "ruta_a_velocidad_libre")}, ensure_ascii=False))


if __name__ == "__main__":
    f = sys.argv[1]
    if f == "matriz":
        fase_matriz()
    elif f == "candidatos":
        fase_candidatos()
    elif f == "sorteo":
        fase_sorteo(sys.argv[2], float(sys.argv[3]), int(sys.argv[4]))
    elif f == "plan":
        fase_plan(sys.argv[2], float(sys.argv[3]) if len(sys.argv) > 3 else 0.0)
