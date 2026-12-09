# Escenario Madrid: código con el que se cerró V v5.3

V es el grafo lógico vial de la Comunidad de Madrid para MATSim 2026.0. Se cerró el 22-11-2026 con **V v5.3 aprobada**. Esta carpeta y los paquetes `org.matsim.project.madrid.*` contienen el código, las configuraciones y los scripts con los que se convirtió, comprobó y ejecutó V en la ejecución final (ola 4, 21 y 22-11-2026).

V es una red técnicamente coherente para MATSim. **No está validada frente al transporte real**: los atributos de regla no están calibrados. Las poblaciones de las configuraciones son artificiales (`demostracion_sintetica`), no demanda de 2026.

Como en [matsim-berlin](https://github.com/matsim-scenarios/matsim-berlin), el código está en GitHub y los datos fuera. Cada dato se localiza por su ruta y su huella SHA-256.

## Paquetes

| Paquete | Qué hace |
|---|---|
| `ultimogiro` | `RouterUltimoGiro`: envuelve SpeedyALT y comprueba la ruta completa, entrada al enlace de destino incluida, contra `DisallowedNextLinks`; si es ilegal, busca la mejor entrada legal. `Ejecutar`: lanzador de MATSim con penalización de acceso, guardia y, con `--ultimo-giro`, este router. `Consultas`: consultas directas al router estándar y al corregido. |
| `conversion` | `ConvertirV5`: tablas de V v5 (`nodos`, `enlaces`, `giros`) a `network.xml.gz` de MATSim, con giros y barreras como `DisallowedNextLinks` por modo. |
| `consistencia` | `ComprobarConsistencia`: reproduce sin población la comprobación de consistencia que hace MATSim al crear el router de cada modo. |
| `comprobacion` | `ComprobarRed`: carga la red con el lector estándar y comprueba atributos, nodos, bucles, `DisallowedNextLinks` y, si se da, los `networkChangeEvents`. |
| `verificacionv` | Verificación de V del 05-11-2026: conversión inicial, `GuardiaGirosQSim` (aborta un vehículo que hace un giro o usa un modo prohibido en QSim), casos mínimos y su prueba JUnit. |
| `permisos` | `PenalizacionAcceso` (coste extra en los enlaces de acceso restringido, leído de `penalizados_V_v5.tsv`) y sus casos mínimos. |
| `peatonal` | Fase P (P v2.1 aprobada): andar por el grafo peatonal P sin simularlo en la cola. Ver [Fase P](#fase-p-andar-por-el-grafo-peatonal-p-p-v21-aprobada). |

`ultimogiro.Ejecutar` usa `permisos.PenalizacionAcceso` y `verificacionv.GuardiaGirosQSim`.

### Nombres antiguos y nuevos

Los cuatro prototipos de la ola 4 vivían fuera del repositorio. Al traerlos solo se ha cambiado la línea `package`; la lógica, los comentarios y los `import` siguen igual, porque no hacía falta tocar ningún `import`. Los comentarios conservan su texto histórico: por ejemplo, el de `RouterUltimoGiro` sigue diciendo que el prototipo no es parte del repositorio.

| Antes (ola 4) | Ahora |
|---|---|
| `g6.RouterUltimoGiro` | `org.matsim.project.madrid.ultimogiro.RouterUltimoGiro` |
| `g6.Ejecutar` | `org.matsim.project.madrid.ultimogiro.Ejecutar` |
| `g6.Consultas` | `org.matsim.project.madrid.ultimogiro.Consultas` |
| `b9.ConvertirV5` | `org.matsim.project.madrid.conversion.ConvertirV5` |
| `p8.ComprobarConsistencia` | `org.matsim.project.madrid.consistencia.ComprobarConsistencia` |
| `v3.ComprobarRed` | `org.matsim.project.madrid.comprobacion.ComprobarRed` |

## Compilar y lanzar

Java 25 y Maven (o el `mvnw` incluido):

```sh
./mvnw compile       # compila
./mvnw test          # CasosMinimosTest y la prueba del ejemplo
./mvnw package       # crea matsim-example-project-0.0.1-SNAPSHOT.jar en la raíz
```

Dentro de una carpeta de OneDrive, `RunMatsimWithoutApplicationTest` puede fallar con `AccessDeniedException`: OneDrive impide borrar la salida anterior de `test/output`. En una copia fuera de OneDrive pasa.

`package` **sobrescribe** el jar de la raíz. El de la ola 4 tiene SHA-256 `5c310cc7f4b3ebb01187cdd131ede9f8e169871a2b6df0ae639a2d45ff3bbd0f`: si se quiere conservar, hay que copiarlo antes.

Comando de la ola 4:

```sh
java -cp "java_classes;matsim-example-project-0.0.1-SNAPSHOT.jar" g6.Ejecutar config --salida dir --semilla 4711 --penal penalizados_V_v5.tsv --ultimo-giro
```

Comando nuevo, con todo dentro del jar:

```sh
java -Xmx10g -cp matsim-example-project-0.0.1-SNAPSHOT.jar org.matsim.project.madrid.ultimogiro.Ejecutar \
  scenarios/madrid/configs/C1_v53.xml --salida <carpeta_nueva> --semilla 4711 \
  --penal <ruta>/penalizados_V_v5.tsv --ultimo-giro
```

Opciones de `Ejecutar`: `--salida` (obligatoria; falla si la carpeta ya existe), `--penal`, `--semilla`, `--ultimo-giro` y `--sin-guardia`. Al terminar escribe `recursos_ejecucion.json` y `guardia_registro.tsv` en la salida.

Otras herramientas, con el mismo `-cp`:

```sh
org.matsim.project.madrid.conversion.ConvertirV5 tablasDir salida.xml.gz nombreRed fuenteSha256 [--sin-giros] [version_logica]
org.matsim.project.madrid.consistencia.ComprobarConsistencia network.xml.gz salida.json car,motorcycle,bus [enlaces_quitados.tsv]
org.matsim.project.madrid.comprobacion.ComprobarRed network.xml.gz salida.json [networkChangeEvents.xml [enlace]]
org.matsim.project.madrid.ultimogiro.Consultas network.xml.gz consultas.tsv salida.tsv
```

## Configuraciones y scripts

`configs/` tiene copias de las configuraciones de la ola 4: C1_v53, R02, T10, T10Vb, BUS_abc y BUSV_abc, más los tipos de vehículo `vehiculos.xml` y `vehiculos_modos_vao.xml`. Solo cambian las rutas: las absolutas pasan a relativas con dos marcadores, que MATSim resuelve desde la carpeta de la configuración:

| Marcador | Debe apuntar a |
|---|---|
| `scenarios/madrid/input/` | `03_Datos/analisis/mapa_gis_madrid/resultados/` de la bóveda |
| `scenarios/madrid/local/` | la carpeta local de trabajo `PhDVault_local`, con las poblaciones y los vehículos del transporte público con PCE escalado |

Se crean como enlaces (Windows: `mklink /J scenarios\madrid\input <ruta>`) o copiando los archivos con la misma estructura. Ambos están en `.gitignore`. Si el repositorio está dentro de OneDrive, mejor crear los enlaces en una copia fuera de OneDrive, para que no intente sincronizar su contenido.

Solo C1_v53 corre sobre V v5.3 (la propuesta del 22-11, cuya red difiere de la aprobada solo en la cabecera). R02, T10, T10Vb, BUS_abc y BUSV_abc corrieron sobre V v5.2 en la ola 4 y apuntan a esos archivos. Para lanzarlas sobre V v5.3 aprobada hay que cambiar el nombre de la red y del horario.

`scripts/`:

- `o4_x3_cola.sh`: la cola de ejecuciones que se usó en la ola 4. Cambian las rutas, que pasan a `MADRID_BOVEDA` y `MADRID_SALIDA`, y el lanzador, que pasa a su paquete nuevo. Uso: `MADRID_BOVEDA=... MADRID_SALIDA=... scenarios/madrid/scripts/o4_x3_cola.sh scenarios/madrid/scripts/cola_4_v53.txt`.
- `cola_4_v53.txt`: la lista de la tanda 4 (C1 sobre V v5.3), sin cambios.
- `o4_p1_poblacion.py`: generador de la población artificial a partir de la matriz agregada de la EDM2018. Se guarda para la trazabilidad: necesita el `o4_comun.py` de la bóveda, la EDM2018 (no pública) y la clase `o4.Precomprobar`, que sigue fuera del repositorio. Solo se ha quitado una ruta personal de un texto del informe.

## Datos (no están en el repositorio)

Los datos no se suben. La fuente de V pesa 788 MB, cada red unos 28 MB y cada horario unos 16 MB. Las poblaciones derivan de la Encuesta Domiciliaria de Movilidad 2018 (EDM2018), que no es pública. Y la fuente de verdad de cada dato es su carpeta aprobada en la bóveda, con su registro de aprobación. Rutas relativas a la raíz de la bóveda.

### V v5.3 aprobada y horario A, B y C v5.3 aprobado (22-11-2026)

Carpetas: `03_Datos/analisis/mapa_gis_madrid/resultados/2026-11-22_V_v5_3_aprobada_20261122/` (V) y `.../2026-11-22_horario_ABC_v5_3_aprobada_20261122/` (horario).

| Dato | Archivo | Bytes | SHA-256 |
|---|---|---:|---|
| Fuente de V (GeoPackage) | `V_v5_3_aprobada_20261122.gpkg` | 788.152.320 | `adbc810a51363220a5a5b2559ae8f7619da0646fec16cbbefebb2d92a071b817` |
| Red base | `matsim/network_V_v5_3_aprobada_20261122.xml.gz` | 27.872.614 | `033f6183ec37597b291a081fcf1796b5d426df95a7feedc87412d093c6f422ed` |
| Red del escenario VAO | `matsim/network_V_v5_3_aprobada_20261122_escenario_VAO.xml.gz` | 28.082.336 | `afa5c209c9ed1d4772ba53837fe59eb2d60e83d780274f3532bad8e0ebad0a3d` |
| networkChangeEvents del escenario VAO | `matsim/networkChangeEvents_VAO.xml` | 20.781 | `bb25bc85e6da269e85f2d82f5a5595d7975d7d1863944792565c5659f3b723fe` |
| Penalizados, base | `matsim/penalizados_V_v5.tsv` | 1.059.961 | `42f178919b858f46546f3e612933e8b08629757d9827c338eab545239c26b446` |
| Penalizados, escenario VAO | `matsim/penalizados_V_v5_escenario_VAO.tsv` | 1.438.909 | `c2079f3f24642c7211104c485f59613b7a883339717d6a358e7d389d358be28c` |
| Horario A, B y C, base | `transitSchedule_9b_completo_ABC_v5_3.xml.gz` | 15.861.149 | `68fe907e9fc04c447263aa2cd7c663d2240bf7f53c8ed7adff4c9c860a2c7008` |
| Horario A, B y C, escenario VAO | `transitSchedule_9b_completo_ABC_v5_3_escenario_VAO.xml.gz` | 15.900.825 | `a87727182b3b318d8dfd0d146ac4150f56d21174536a9809945e978a36093310` |
| Vehículos del horario | `transitVehicles_9b_completo.xml` | 3.397.368 | `95124dbbb7dbfd2cf58a82d282a124d5a9161fdc8d8e43beb998abce5ffebc4e` |

### Entradas de las configuraciones de la ola 4

Bajo `input/` (resultados de la bóveda):

| Archivo | Bytes | SHA-256 |
|---|---:|---|
| `2026-11-22_V_v5_3/matsim/network_V_v5_3_20261122.xml.gz` | 27.872.607 | `728c3474202f8bdaf17a68893a77794374fcd7ba80064acd14a848704bda1dea` |
| `2026-11-21_V_v5_2/matsim/network_V_v5_2_20261121.xml.gz` | 27.872.506 | `3cf2e57b33e35dc44f266aa3715f86a6ae4e64d9def4bc1c41d2307054b59e3c` |
| `2026-11-21_V_v5_2/matsim/network_V_v5_2_20261121_escenario_VAO.xml.gz` | 28.082.290 | `895e7e88b0e4fefb0fb70d457489ff75105c466ca6bccfdabf971ee120aae067` |
| `2026-11-21_V_v5_2/matsim/networkChangeEvents_VAO.xml` | 20.781 | `bb25bc85e6da269e85f2d82f5a5595d7975d7d1863944792565c5659f3b723fe` |
| `2026-11-21_V_v5_2/horario_ABC/transitSchedule_9b_completo_ABC.xml.gz` | 15.861.177 | `b762896aac7fa1240af64eac5369755069f6b1fdde5d4473a19b4fd9902e862e` |
| `2026-11-21_V_v5_2/horario_ABC/transitSchedule_9b_completo_ABC_escenario_VAO.xml.gz` | 15.900.869 | `dba072ac4db2834bdf51dbe3f6190ca8eedbbb3c246e8a5e9a1d0f4b39b6be6f` |
| `2026-11-20_autobus_9b_v2/aprobada_20261120/transitSchedule_9b_completo.xml.gz` | 15.836.678 | `262e4594c90079bd7488f1350730e428861573a65f105c4915f0094c71809784` |
| `2026-11-20_autobus_9b_v2/aprobada_20261120/transitSchedule_9b_completo_escenario_VAO.xml.gz` | 15.875.354 | `343351e6e85ad0b5dc58d42d1375a7fb1a9d692bf34c3aa9c7aa4b8047c71435` |
| `2026-11-20_autobus_9b_v2/aprobada_20261120/transitVehicles_9b_completo.xml` | 3.397.368 | `95124dbbb7dbfd2cf58a82d282a124d5a9161fdc8d8e43beb998abce5ffebc4e` |
| `2026-11-18_autobus_v3_aprobada_20261118/prueba_completa/vehiculos_modos.xml` | 1.015 | `43cfd04bc8038b2f92764ddc518b03261d31987359b752ccb88c4bfcacb2c0e8` |

Bajo `local/` (carpeta local, no publicada). Las poblaciones G02b, G10 y G10b se generaron con `o4_p1_poblacion.py` a partir de la EDM2018.

| Archivo | Bytes | SHA-256 |
|---|---:|---|
| `v3_2_20261119/matsim/c1/plans_C_v3.xml.gz` | 207.977 | `93b5ea40424c338802535827f3af50cedbe4082a1e9bde8858aadc721ceeb2d6` |
| `v3_2_20261119/matsim/bus/plans_piloto_v3.xml.gz` | 132.371 | `fce34de42e06e8528e866c04203b733407798301e461e446d07514f7eda4ded2` |
| `ola4_20261121/poblacion/G02b/plans_G02b.xml.gz` | 5.435.521 | `2fa2ac0df3af2d52533637544f7b964e7a9b4e33b16cd161e42f72e21af8f64f` |
| `ola4_20261121/poblacion/G10/plans_G10.xml.gz` | 27.173.982 | `b2b2ef6d564fb83ac391b22cc6d6597332dedfbd33d4e6527c2db26dfb68d76f` |
| `ola4_20261121/poblacion/G10b/plans_G10b_VAO.xml.gz` | 27.440.337 | `613c0929e0ab946d30267aa9769b4e7f71a01de4ab7d9b2371e251dfbfe492b2` |
| `ola4_20261121/matsim/transitVehicles_pce02.xml` | 3.397.379 | `fa2f64a9058deec30c7468d48bc7b5bac0c71a1ddee429978ab17b48ab3eab41` |
| `ola4_20261121/matsim/transitVehicles_pce10.xml` | 3.397.376 | `10aa0b5c1df91aa93397d8e48852d1f3493482adbdc39d68c5f3b5f0c9fa067a` |

## Límites conocidos

- **6 requisitos fallidos, aceptados por escrito el 22-11-2026.** C-11 (condicionales y horarios) y S-08 se descartaron el 10-11. S-09, S-11, S-27 y F-07b son límites de MATSim, aceptados y mitigados.
- **D04, pendiente conocido.** Es un ramal con `access=no` en OSM, pintado y sin barrera en la ortofoto. Sigue solo para autobús hasta tener una fuente del cierre; si no la hay, habrá que decidir si se abre a coche y moto (312 m de rodeo).
- **La guardia debe olvidar el historial cuando el vehículo aparca.** `GuardiaGirosQSim` guarda el historial del vehículo entre viajes. En T10 abortó 4 vehículos que completaron una secuencia prohibida de varios enlaces entre dos viajes: llegaron por los primeros enlaces, aparcaron en uno intermedio y salieron por el último. Se evitó con la regla de colocación de actividades (ningún enlace intermedio de una secuencia), con 0 abortos después. **Corregido con la fase P:** la guardia borra el historial del vehículo al recibir `VehicleLeavesTrafficEvent` y al empezar cada iteración; `new GuardiaGirosQSim(escenario, false)` reproduce el comportamiento anterior. Casos G1a y G1b de `CasosMinimosP`.
- `RouterUltimoGiro` elige la mejor ruta legal entre las que entran al destino por cada predecesor, hasta 3 niveles. No es un óptimo global demostrado.
- Con 4 hilos de QSim, los eventos del mismo segundo pueden salir en otro orden de una ejecución a otra. Las rutas y el registro de la guardia no cambian.

## Fase P: andar por el grafo peatonal P (P v2.1 aprobada)

P es el grafo lógico peatonal: aceras, pasos de peatones, sendas, calles peatonales y, donde OpenStreetMap no dibuja acera, el eje de la calle. Es una red propia, sin nodos comunes con V. **P v2.1 se aprobó el 08-12-2026 (GeoPackage `f9f1bdad…`, red `75176f9c…`, `v_a_p` `2482f070…`, `paradas_a_p` `1a239b8c…`). Sus tiempos son supuestos sin calibrar, y el factor 3, el tope de 1.500 m en los accesos y la regla de andar más son supuestos provisionales, no calibración.** En la red conjunta V + P, los enlaces de P llevan solo el modo `walk` y estos atributos:

| Atributo del enlace | Significado |
|---|---|
| `tipo` | Acera, cruce, senda, eje, conector de parada… |
| `p_estado` | Ausente en la red abierta. `restringida`: «solo destino» (recinto, urbanización, aparcamiento, interior de un edificio) y lo abierto que solo se alcanza por ahí. `trozo`: trozo suelto, sin unión con la red principal. |
| `demora_cruce_s` | Espera media de los cruces del enlace, en segundos. Ya está dentro de su velocidad: `freespeed` = longitud / (tiempo andando + espera). |
| `cruce_p_cero`, `cruce_max_s`, `grupo_cruce` | Datos para sortear la espera en el futuro. Hoy no se usan: se cobra la media. |

Qué hace MATSim con P:

- **`walk` se enruta por P y no se simula en la cola.** `walk` no está en `routing.networkModes` ni en `qsim.mainMode`. `RutaPeatonalP` calcula el camino más rápido por P y devuelve un solo tramo, que QSim teletransporta durante ese tiempo. La secuencia de enlaces de P va en la descripción de la ruta, y la espera en cruces, en el atributo `esperas_cruces_s` del tramo.
- **«Solo destino».** Un enlace `restringida` solo se usa al principio o al final de un tramo a pie, nunca de paso: se entra en un recinto si es el destino y se sale si es el origen, pero no se atraviesa. `GrafoP` lo resuelve con tres capas en la búsqueda (salida, red abierta y llegada).
- **Sin tramos en línea recta.** Si no hay camino por P, el viaje no se puede hacer: el módulo devuelve un tramo con el modo `sin_camino_p`, que nunca se simula. `SinCaminoP` retira a esa persona antes de la primera simulación y la anota en `sin_camino_P.tsv` (persona, viaje, causa y distancia). En las iteraciones siguientes, un plan nuevo inviable se descarta y la persona sigue con otro de los suyos.
- **Tope a pie, medido por el camino de P.** Un viaje no se hace entero a pie si su camino por P mide más que el tope (`--p-tope-a-pie`, 3.948 m por defecto). Si tampoco hay ruta de transporte público, el viaje es inviable. El mismo tope vale para el tramo a pie de acceso o de salida de una parada (`--p-tope-acceso` lo cambia solo para esos tramos): una parada cuyo camino por P lo supera no es candidata.
- **Transporte público.** `RaptorPorP` envuelve al módulo de SwissRailRaptor sin modificarlo:
  - *paradas de acceso y de salida:* `BuscadorParadasP` sustituye al buscador del Raptor. Elige las paradas a 970 s o menos **por P**; si hay menos de dos, la más rápida más 149 s. Ninguna a más del tope por P; `swissRailRaptor…maxRadius` se pone en ese mismo valor (3.948 m);
  - *transbordos:* `ModuloP` carga en `minimalTransferTimes` los pares de paradas a 187 s o menos por P, y el radio en línea recta del Raptor se pone a 0 (`transitRouter.maxBeelineWalkConnectionDistance = 0`; si no, `ModuloP.preparar` falla);
  - *viaje entero a pie:* se anda solo si `factor × coste de andar por P < coste del viaje en transporte público` (`--p-factor-andar`, 1 por defecto; mismo sentido que `directWalkFactor`). Con `inf` nunca se anda el viaje entero si hay ruta;
  - *segunda consulta:* cuando andando se llega a la parada de bajada antes que en el autobús, el Raptor no guarda esa llegada y no devuelve ninguna ruta, aunque el autobús exista. Si la primera consulta no trae transporte público y hay paradas en los dos extremos, `RaptorPorP` repite la consulta sin dejar andar de parada en parada antes de subir: `BuscadorParadasP` reparte las mismas paradas en dos grupos sin paradas comunes (cada una, en el extremo del que está más cerca por P). La ruta que salga lleva autobús y se compara con andar como cualquier otra;
  - *autobús con el que se anda más:* con `--p-sin-autobus-si-se-anda-mas`, no se coge el transporte público si con él se anda lo mismo o más que yendo a pie. Se compara la suma de los tiempos de los tramos a pie del viaje (acceso, transbordos y salida, por P) con el tiempo de andar el viaje entero por P; si es igual o mayor y el viaje entero cabe en el tope, se anda entero. No depende del factor;
  - *acceso fundido:* con acceso intermodal, SwissRailRaptor intercala a menudo un «transbordo» a pie entre el acceso y la primera subida (`hasIntermodalAccess` en `SwissRailRaptorCore.calcLeastCostRoute`). `RaptorPorP` sustituye todo lo que se anda antes de la primera subida, y después de la última bajada, por un solo tramo directo por P.
- **Conexión de P con V y con las paradas.** `ConectoresP` lee dos tablas hechas en el SIG: `paradas_a_p.tsv` (parada → enlace de P que termina en su ancla) y `v_a_p.tsv` (enlace de V → enlace de la red principal de P: mismo eje o acera de la derecha). Las filas con `via = reserva` son enlaces de V sin vía andable a lo largo (vías rápidas): van al enlace más cercano de la red principal y se cuentan aparte.
- **P no entra en QSim.** `ModuloP.preparar` copia P a un grafo compacto (`GrafoP`) y saca sus enlaces de la red del escenario; `output_network.xml.gz` solo lleva V.
- **Guardia de giros:** olvida el historial al aparcar (ver Límites conocidos).

| Clase (`peatonal`) | Qué hace |
|---|---|
| `GrafoP` | Enlaces `walk` de la red en vectores, con su estado y su espera; árbol de caminos con límite de tiempo, directo e inverso, con la regla de «solo destino». |
| `ConectoresP` | Lleva cada extremo de viaje a un punto de P: parada, enlace de P, tabla V → P (regla o reserva) o, en último caso y contado aparte, el enlace más cercano de la red principal. |
| `RutaPeatonalP` | Módulo de ruta de `walk`: camino exacto entre los dos puntos, tope del viaje entero a pie por el camino y viaje inviable si no hay camino. |
| `BuscadorParadasP` | Paradas de acceso y de salida del transporte público por el tiempo por P, con el tope de distancia por P. |
| `RaptorPorP` | Módulo de ruta del transporte público con todo lo que se anda por P; decide el viaje entero a pie y, si se pide, escribe el registro de decisiones. |
| `SinCaminoP` | Retira y anota a las personas con un viaje inviable. |
| `ModuloP` | Instala los módulos, carga los tiempos de transbordo y retira P de la red de QSim. Sus `Opciones` reúnen los umbrales. |
| `EjecutarP` | Lanzador: `ultimogiro.Ejecutar` más P. Sin `--p-v-a-p` y `--p-paradas`, andar sigue teletransportado. |
| `CasosMinimosP`, `CasosMinimosPv2` | 37 casos mínimos sobre una red de juguete; su prueba JUnit es `CasosMinimosPTest`. |

Configuración que necesita `ModuloP` (ver `configs/P03.xml`): `teleportedModeParameters` de `walk` (da la velocidad en llano), `swissRailRaptor.useIntermodalAccessEgress = true` con un solo `intermodalAccessEgress` de modo `walk` y sin filtros, `transitRouter.directWalkFactor` muy alto (la comparación con andar la hace `RaptorPorP`), `transitRouter.maxBeelineWalkConnectionDistance = 0` y `maxRadius` del acceso intermodal igual al tope a pie.

```sh
java -Xmx18g -cp matsim-example-project-0.0.1-SNAPSHOT.jar org.matsim.project.madrid.peatonal.EjecutarP \
  scenarios/madrid/configs/P03.xml --salida <carpeta_nueva> --semilla 4711 \
  --penal <ruta>/penalizados_V_v5.tsv --ultimo-giro \
  --p-v-a-p <ruta>/v_a_p.tsv --p-paradas <ruta>/paradas_a_p.tsv
```

| Opción de `EjecutarP` | Por defecto | Qué hace |
|---|---|---|
| `--p-tope-a-pie m` | 3948 | Tope del viaje entero a pie, en metros por el camino de P. 0 = sin tope. |
| `--p-tope-acceso m` | el anterior | Tope del tramo a pie de acceso o de salida de una parada, en metros por el camino de P. |
| `--p-transbordo recta` o `P:umbral_s` | `P:187` | Criterio de los pares de transbordo: radio en línea recta de la configuración o tiempo por P. |
| `--p-acceso recta` o `P:umbral_s:ampliacion_s` | `P:970:149` | Criterio de las paradas de acceso: buscador del Raptor o tiempo por P. |
| `--p-factor-andar f` | 1.0 | Factor del coste de andar el viaje entero frente al transporte público. `inf`: no se anda si hay ruta. |
| `--p-sin-autobus-si-se-anda-mas` | no | No se coge el transporte público si con él se anda, en tiempo y por P, lo mismo o más que yendo a pie. |
| `--p-registro-decisiones` | no | Escribe `decisiones_tp.tsv`: por viaje, el coste en transporte público, el de andar, la decisión, la consulta que dio la ruta (1 o 2), las líneas, las paradas de subida y de bajada, el tiempo en transporte público y lo que se anda con él. |
| `--tp-subir-cualquier-linea` | no | Opción E. El viajero sube a cualquier línea que pare en su parada de bajada, no solo a la de su plan (`transit.boardingAcceptance = checkStopOnly`; en MATSim 2026.0 no se puede poner en el XML). `recursos_ejecucion.json` anota `tp_subida`: `checkStopOnly` con la opción y `checkLineAndStop` sin ella. Ver [Opción E](#opción-e-subir-a-cualquier-línea-que-pare-en-la-bajada). |
| `--retirar-personas archivo` | no | Retira antes de empezar a las personas de la lista (una por línea, con cabecera). Vale con y sin P: sirve para comparar varias ejecuciones con las mismas personas. |
| `--p-escala-tiempo f` | 1.0 | Multiplica todos los tiempos de P (sensibilidad de la velocidad). |

`configs/P03.xml` es la configuración de P v2.1 (población G02b, semilla 4711, muestra del 2 %, diez iteraciones) y `configs/P03_it0.xml`, la misma con una sola iteración.

### P v2.1 aprobada (08-12-2026)

Datos de P v2.1 (no están en el repositorio), en `03_Datos/analisis/mapa_gis_madrid/resultados/2026-12-08_P_v2_1_aprobada_20261208/`:

| Archivo | Bytes | SHA-256 |
|---|---:|---|
| `P_v2_1_aprobada_20261208.gpkg` | 775.606.272 | `f9f1bdad6921f3e634984212eba860d0aceecb372bcc292f2148f13d3868f9ec` |
| `matsim/network_V_v5_3_P_v2_1_aprobada_20261208.xml.gz` | 67.782.059 | `75176f9cb1a02b2c33f73d2d4169862eaeff0e9f41b3c3f4c80b5b2ad12ad7fb` |
| `matsim/v_a_p_P_v2_1_aprobada_20261208.tsv` | 43.482.611 | `2482f070d68318f8db4cc657b4a82994bd13dbc624158b971b28c4882f42a33e` |
| `matsim/paradas_a_p_P_v2_1_aprobada_20261208.tsv` | 1.199.557 | `1a239b8cced0b9dcea7b5a86cb56ee44fa3a9488631ab0520bc8d952e5cc44a7` |

La aprobación alcanza a esos cuatro archivos. P v2.1 es P v2 con tres clases de corrección: se quitan cruces a ras supuestos sobre carreteras y vías rápidas donde no hay paso de peatones, se corrige el nivel de pasos inferiores y puentes, y se añaden unas pocas uniones que faltaban. `paradas_a_p` no cambia.

En la red conjunta, el texto de los 585.070 enlaces de V es idéntico, línea a línea, al de la red de V v5.3 aprobada; los 1.807.122 enlaces de P llevan solo `walk`.

Memoria: con la población del 2 %, una iteración usa hasta 16,3 GB con `-Xmx18g`, y las diez iteraciones con `-Xmx20g`, hasta 21 GB. En un equipo de 32 GB no cabe otra tarea pesada a la vez.

### Opción E: subir a cualquier línea que pare en la bajada

En MATSim, el viajero de transporte público solo sube a la línea y la ruta de su plan. Si pierde ese autobús, espera el siguiente de la misma línea aunque pase otro que le lleve. Con `--tp-subir-cualquier-linea`, sube al primer vehículo que pare en su parada de bajada. **Adoptada el 07-12-2026: se usa en las ejecuciones con transporte público desde entonces.**

- Efecto medido con P v2 (G02b al 2 %, semilla 4711, iteración 10): las personas que no terminan el día bajan de 358 a 241, las esperas de más de 60 minutos de 267 a 166, y el tiempo dentro del vehículo por tramo sube un 0,8 %.
- Las ejecuciones con E y sin E no se pueden mezclar en una comparación: hay que repetir el control con la misma opción.

Límites de E:

- **Es un arreglo parcial.** No hay replanificación durante el día: quien pierde su autobús solo puede coger otro que pare en su bajada. No cambia de hora ni de modo, y al día siguiente repite el mismo plan. El autobús planificado se pierde igual que sin E (19 % de los tramos de autobús).
- **La línea usada deja de ser la del plan,** así que las tablas por línea cambian de significado.
- **El retraso de los autobuses es un límite declarado.** Los autobuses circulan con el tráfico de V y llegan tarde, y el router planifica con el horario teórico. Quienes no terminan el día quedan fuera de las comparaciones.
- No hay `TimeAllocationMutator`, elección de modo, Metro ni Cercanías: son trabajo futuro.
- Medido con una semilla, la iteración 10, población artificial y solo autobuses.

Límites de P v2.1, que quedan declarados y no aprobados: 116 tramos de P (6,6 km) son andables por el eje de una vía `trunk` o `trunk_link` y no se han revisado caso a caso; 128 cruces supuestos sobre vía rápida se quedan por regla, sin mirarlos uno a uno; y al comparar dos versiones de P, unos 2 viajes de cada 10.000 cambian de ruta lejos de todo cambio del grafo, por desempate entre rutas de igual coste (la causa es una hipótesis sin comprobar).

Límites de la fase P: los umbrales y las esperas son supuestos sin calibrar; el factor de andar es una penalización para que esta población, que eligió el autobús, lo siga cogiendo, y no una calibración; sin la opción `--p-sin-autobus-si-se-anda-mas`, con ese factor hay viajes cortos en autobús en los que se anda más que yendo a pie; el horario solo tiene autobuses, así que los viajes a pie largos y las personas retiradas hay que volver a mirarlos cuando entren Metro, Cercanías y Metro Ligero; un viaje con el origen y el destino en el mismo punto se anda siempre; el acceso a pie al coche aparcado (`accessEgressModeToLink`) solo está probado en un caso mínimo; una actividad en un trozo suelto de P no tiene camino y su persona se retira; `BuscadorParadasP` no replica los filtros por persona o por parada del acceso intermodal de SwissRailRaptor ni su elección aleatoria del modo de acceso, y falla si la configuración los usa.

### Comprobación de la fase P del 08-12-2026 (P v2.1)

- Los 37 casos mínimos pasan (`CasosMinimosP` y `CasosMinimosPv2`). `mvnw test` da 3 pruebas de 3 (09-12-2026, en una copia fuera de OneDrive).
- Prueba de una iteración (población G02b al 2 %, semilla 4711, 1,34 m/s) con `--p-factor-andar 3 --p-tope-acceso 1500 --p-sin-autobus-si-se-anda-mas` y la red de P v2.1: 31.850 viajes de 15.925 personas; 0 tramos a pie sin ruta por P, 0 por enlaces de V, 0 con un enlace «solo destino» de paso, 0 viajes enteros a pie de más de 3.948 m y 0 accesos de más de 1.500 m. Viaje entero a pie: 1.591 viajes.
- Cobertura (20 % de la población en dos partes, solo enrutado): 318.520 viajes con los mismos controles a 0.
- Prueba de diez iteraciones con las mismas opciones y `--tp-subir-cualquier-linea`: `"tp_subida":"checkStopOnly"`. En la iteración 10, 241 personas no terminan el día (241 con P v2; 211 en el control con andar teletransportado), hay 166 esperas de más de 60 minutos que terminan (166; 130) y 43.070 tramos de autobús (43.072; 41.343). P v2.1 no cambia las medidas de transporte público de P v2.
- Límites: una semilla, población artificial y solo autobuses.

## Comprobación del 23-11-2026

Compilación y pruebas JUnit superadas. Los 12 casos mínimos del último giro pasan con el router en su paquete nuevo, con resultados idénticos a la ola 4. C1 sobre V v5.3 (5.000 personas, semilla 4711) da 0 abortos de la guardia en 602.643 comprobaciones y las 5.000 rutas iguales a las de la ola 4, tanto con la red de la propuesta como con la aprobada.
