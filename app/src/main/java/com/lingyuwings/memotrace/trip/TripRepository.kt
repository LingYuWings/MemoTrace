package com.lingyuwings.memotrace.trip

class TripRepository(private val dao: TripDao) {
    fun observeTrips() = dao.observeTrips()

    suspend fun createTrip(title: String): Long {
        val normalized = requireNotNull(normalizeTripTitle(title))
        return dao.insert(Trip(title = normalized))
    }

    suspend fun renameTrip(tripId: Long, title: String) {
        val normalized = requireNotNull(normalizeTripTitle(title))
        dao.rename(tripId, normalized)
    }

    suspend fun deleteTrip(tripId: Long) {
        dao.deleteById(tripId)
    }
}
