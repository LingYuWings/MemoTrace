package com.lingyuwings.memotrace.trip

class TripRepository(private val dao: TripDao) {
    fun observeTrips() = dao.observeTrips()

    suspend fun createTrip(title: String): Long {
        val normalized = requireNotNull(normalizeTripTitle(title))
        return dao.insert(Trip(title = normalized))
    }
}
