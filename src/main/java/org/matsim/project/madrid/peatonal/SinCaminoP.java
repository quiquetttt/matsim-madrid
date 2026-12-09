package org.matsim.project.madrid.peatonal;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.api.core.v01.population.Route;
import org.matsim.core.controler.events.BeforeMobsimEvent;
import org.matsim.core.controler.events.IterationStartsEvent;
import org.matsim.core.controler.listener.BeforeMobsimListener;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.facilities.Facility;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Viajes que no se pueden hacer: en P v2 no hay tramos a pie en linea recta. Cuando un viaje necesita andar y no hay
 * camino por P, o habria que hacerlo entero a pie y supera el tope de distancia, el modulo de ruta devuelve un tramo
 * con el modo {@link #MODO}, que no se simula nunca. Al empezar la primera iteracion, con los planes recien enrutados,
 * esta clase retira de la poblacion a las personas cuyo plan lleva un tramo asi y las anota (iteracion, persona, viaje,
 * causa, distancia en linea recta y enlaces); no vuelven. En las iteraciones siguientes, si el plan que sale de
 * replanificar es inviable, se descarta ese plan y la persona sigue con otro de los suyos. El registro se escribe en
 * sin_camino_P.tsv.
 */
public final class SinCaminoP implements IterationStartsListener, BeforeMobsimListener {

	public static final String MODO = "sin_camino_p";
	public static final String SIN_CAMINO = "sin_camino_por_P";
	public static final String SUPERA_TOPE = "a_pie_supera_el_tope";
	public static final String SIN_TP_Y_SUPERA_TOPE = "sin_ruta_de_transporte_publico_y_a_pie_supera_el_tope";
	public static final String SIN_TP_NI_CAMINO = "sin_ruta_de_transporte_publico_ni_camino_por_P";
	public static final String TRANSBORDO_SIN_CAMINO = "transbordo_sin_camino_por_P";
	public static final String CABECERA = "iteracion\tpersona\tviaje\tcausa\trecta_m\tenlace_origen\tenlace_destino";

	/** tramos inviables devueltos por los modulos de ruta (un mismo viaje puede enrutarse varias veces) */
	public static final AtomicLong TRAMOS = new AtomicLong();

	public final List<String> registro = Collections.synchronizedList(new ArrayList<>());
	public final AtomicLong personasRetiradas = new AtomicLong();
	public final AtomicLong planesDescartados = new AtomicLong();

	/** tramo que marca un viaje como inviable; la causa va en la descripcion de la ruta y la linea recta en su distancia */
	static Leg tramo(Person persona, Facility de, Facility a, double salida, String causa) {
		TRAMOS.incrementAndGet();
		Leg leg = PopulationUtils.createLeg(MODO);
		Route route = RouteUtils.createGenericRouteImpl(enlaceDe(de), enlaceDe(a));
		route.setTravelTime(0.0);
		route.setDistance(RutaPeatonalP.recta(de, a));
		route.setRouteDescription(causa);
		leg.setRoute(route);
		leg.setDepartureTime(salida);
		leg.setTravelTime(0.0);
		return leg;
	}

	static List<Leg> lista(Person persona, Facility de, Facility a, double salida, String causa) {
		List<Leg> o = new ArrayList<>(1);
		o.add(tramo(persona, de, a, salida, causa));
		return o;
	}

	private static Id<Link> enlaceDe(Facility f) {
		try {
			return f.getLinkId();
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** antes que los demas: MATSim prepara la puntuacion de cada persona al empezar la iteracion */
	@Override
	public double priority() {
		return 1.0e9;
	}

	/** primera iteracion: los planes se acaban de enrutar; las personas con un viaje inviable se retiran */
	@Override
	public void notifyIterationStarts(IterationStartsEvent ev) {
		if (ev.getIteration() != ev.getServices().getConfig().controller().getFirstIteration()) {
			return;
		}
		Population pob = ev.getServices().getScenario().getPopulation();
		List<Id<Person>> fuera = new ArrayList<>();
		for (Person p : pob.getPersons().values()) {
			if (p.getSelectedPlan() != null && anotaInviables(ev.getIteration(), p, p.getSelectedPlan(), "")) {
				fuera.add(p.getId());
			}
		}
		for (Id<Person> id : fuera) {
			pob.removePerson(id);
		}
		personasRetiradas.addAndGet(fuera.size());
	}

	/**
	 * Iteraciones siguientes: si el plan nuevo que sale de replanificar es inviable (por ejemplo, a otra hora ya no hay
	 * autobus), ese plan se descarta y la persona sigue con otro de los que ya tenia, que eran viables. Se anota.
	 */
	@Override
	public void notifyBeforeMobsim(BeforeMobsimEvent ev) {
		if (ev.getIteration() == ev.getServices().getConfig().controller().getFirstIteration()) {
			return;
		}
		for (Person p : ev.getServices().getScenario().getPopulation().getPersons().values()) {
			Plan plan = p.getSelectedPlan();
			if (plan == null || !anotaInviables(ev.getIteration(), p, plan, "plan_descartado:")) {
				continue;
			}
			Plan otro = null;
			for (Plan q : p.getPlans()) {
				if (q != plan && !esInviable(q) && (otro == null || (q.getScore() != null && (otro.getScore() == null || q.getScore() > otro.getScore())))) {
					otro = q;
				}
			}
			if (otro == null) {
				throw new IllegalStateException("La persona " + p.getId() + " se queda sin ningun plan viable en la iteracion " + ev.getIteration());
			}
			p.removePlan(plan);
			p.setSelectedPlan(otro);
			planesDescartados.incrementAndGet();
		}
	}

	private static boolean esInviable(Plan plan) {
		for (Leg l : TripStructureUtils.getLegs(plan)) {
			if (MODO.equals(l.getMode())) {
				return true;
			}
		}
		return false;
	}

	/** anota los viajes inviables del plan; devuelve si hay alguno */
	private boolean anotaInviables(int iteracion, Person p, Plan plan, String prefijo) {
		boolean inviable = false;
		int k = 0;
		for (TripStructureUtils.Trip viaje : TripStructureUtils.getTrips(plan)) {
			k++;
			for (Leg l : viaje.getLegsOnly()) {
				if (MODO.equals(l.getMode())) {
					inviable = true;
					Route r = l.getRoute();
					registro.add(String.format(Locale.ROOT, "%d	%s	%d	%s%s	%.0f	%s	%s", iteracion, p.getId(), k, prefijo, r == null ? "" : r.getRouteDescription(),
							r == null ? 0.0 : r.getDistance(), viaje.getOriginActivity().getLinkId(), viaje.getDestinationActivity().getLinkId()));
				}
			}
		}
		return inviable;
	}
}
