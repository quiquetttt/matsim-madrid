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
- **La guardia debe olvidar el historial cuando el vehículo aparca.** `GuardiaGirosQSim` guarda el historial del vehículo entre viajes. En T10 abortó 4 vehículos que completaron una secuencia prohibida de varios enlaces entre dos viajes: llegaron por los primeros enlaces, aparcaron en uno intermedio y salieron por el último. Se evitó con la regla de colocación de actividades (ningún enlace intermedio de una secuencia), con 0 abortos después. Queda por corregir en la guardia para la fase P.
- `RouterUltimoGiro` elige la mejor ruta legal entre las que entran al destino por cada predecesor, hasta 3 niveles. No es un óptimo global demostrado.
- Con 4 hilos de QSim, los eventos del mismo segundo pueden salir en otro orden de una ejecución a otra. Las rutas y el registro de la guardia no cambian.

## Comprobación del 23-11-2026

Compilación y pruebas JUnit superadas. Los 12 casos mínimos del último giro pasan con el router en su paquete nuevo, con resultados idénticos a la ola 4. C1 sobre V v5.3 (5.000 personas, semilla 4711) da 0 abortos de la guardia en 602.643 comprobaciones y las 5.000 rutas iguales a las de la ola 4, tanto con la red de la propuesta como con la aprobada.
