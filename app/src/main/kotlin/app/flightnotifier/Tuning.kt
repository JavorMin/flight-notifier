package app.flightnotifier

/** Every tuning value, in one place. Those for recognising and predicting come from Phase 1 (`tools/predict.py`). */
object Tuning {
    // The resident's settings: starting value, allowed values and step
    const val RANGE_KM = 5.0
    val RANGES_KM = 0.5..5.0        // CONTEXT.md: at most 5 km. Below 0.5 km, a track's ordinary wobble would decide it
    const val RANGE_STEP_KM = 0.5
    const val CEILING_M = 1500.0
    val CEILINGS_M = 300.0..3000.0  // a 3 degree glide path is at 300 m about 6 km out, at 3,000 m about 57 km out
    const val CEILING_STEP_M = 100.0
    const val LEAD_TIME_MIN = 5
    val LEAD_TIMES_MIN = listOf(5, 10, 15)  // the last is offered as "up to 15 minutes" (agreed 2026-10-04)
    const val QUIET_FROM_MIN = 23 * 60  // Quiet hours, as minutes after midnight, once switched on
    const val QUIET_UNTIL_MIN = 7 * 60
    const val HOME_ACCURACY_M = 100.0  // a location the phone knows no better than this is shown on the map to confirm,
                                       // not set as Home at once: Range can be as small as 0.5 km
    const val FAR_AIRPORT_M_PER_KM = 33.0  // the far-Airport warning: Gatwick's lowest Landings were this high per km
                                           // from the Airport (about 1.9 degrees: level flight far out keeps them
                                           // below the 3 degree glide path), so beyond Ceiling / this + Range they
                                           // are above the Ceiling

    // Recognising Airport traffic. Heights are pressure altitude, as Data sources report them, less the Airport's height
    // above sea level; so is the Ceiling.
    const val AIRPORT_KM = 3.0          // at the Airport: on the ground, or below AIRPORT_FT within AIRPORT_KM of it.
                                        // An airport in adsbdb's route table this close is the Airport
    const val AIRPORT_FT = 1000.0
    const val TRAFFIC_MAX_FT = 20000.0  // highest a Landing is recognised: 15 minutes out is 14,000 to 19,500 ft at Gatwick
    const val TRAFFIC_MAX_KM = 110.0    // furthest a Landing is recognised: 15 minutes out is 75 to 105 km
    const val DESCENT_FPM = -300.0      // a Landing descends at least this fast while heading closer to the Airport;
                                        // a Takeoff that has left the Airport does not
    const val CLIMB_FPM = 300.0         // climbing this fast ends a Landing, and makes a Takeoff of an aircraft in the
                                        // air over the Airport
    const val TAKEOFF_S = 300.0         // a Takeoff is not descending, and was at the Airport at most this long ago

    // Predicting a Pass
    const val LINED_UP_KM = 2.0        // a Landing's straight line counts only if it passes this close to the Airport
    const val STRAIGHT_LINE_S = 300.0  // how far ahead the current track is extended in a straight line
    const val HOLD_S = 120.0           // an Alert outlives its prediction by this much, and by a poll at least, unless
                                       // its Pass time has gone by
    const val FORGET_S = 600.0         // an aircraft not seen for this long is forgotten
    const val MAX_GAP_S = 120.0        // positions further apart than this are not joined into a track

    // Predicting a Pass 10 to 15 minutes out, from the routes of recent Landings (docs/pass-prediction.md)
    const val FLOW_LANDINGS = 3  // the Flow takes Landings over Home when FLOW_OVER_HOME of the last FLOW_LANDINGS
    const val FLOW_OVER_HOME = 2 // passed it; only then are routes used
    const val ROUTES = 10        // how many recent Landings that passed Home are kept as routes
    const val MATCH_KM = 4.0     // a route matches if it flew this close to the aircraft's position,
    const val MATCH_FT = 1000.0  // height
    const val MATCH_DEG = 45.0   // and heading
    const val MATCHES = 2        // routes needed before the median of their times to Home is trusted

    // Polling the Free Data source
    const val QUERY_RADIUS_NM = 60     // around the Airport; ticket 05 needs this much to see Landings 15 minutes out
    const val POLL_S = 30L
    const val POLL_CLOSE_S = 15L  // while the next Pass is under CLOSE_S away, so that its countdown corrects sooner
    const val CLOSE_S = 180.0     // and a Takeoff, announced a minute or less ahead, gets it at once
    const val MAX_BACKOFF_S = 600L

    // Polling Flightradar24, which charges 8 credits for each aircraft in an answer and 1 for an empty one. At
    // Gatwick that is 430 to 880 credits an hour at the busiest (2026-10-04 recordings)
    const val FR24_POLL_S = 180L  // every few minutes. Too far apart to learn the Flow, so Alerts come from the straight
                                  // line alone, at most STRAIGHT_LINE_S ahead; that must stay longer than this
    const val FR24_BOX_KM = 25.0  // asked for aircraft up to this far east, west, north and south of Home: at 250
                                  // knots, the most below 10,000 ft, an aircraft flies 23 km between polls

    // The diagnostic log
    const val LOG_BYTES = 500_000  // each of its two files: together weeks of Passes at a busy Airport
}
