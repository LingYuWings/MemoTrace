package com.lingyuwings.memotrace.trip

class TripRepository(private val dao: TripDao) {
    fun observeTrips() = dao.observeTrips()

    suspend fun createTrip(title: String): Long {
        val normalized = requireNotNull(normalizeTripTitle(title))
        return dao.insert(Trip(title = normalized))
    }

    suspend fun editTrip(tripId: Long, title: String, note: String) {
        val normalized = requireNotNull(normalizeTripTitle(title))
        dao.edit(tripId, normalized, note.trim().ifEmpty { null })
    }

    suspend fun deleteTrip(tripId: Long) {
        dao.deleteById(tripId)
    }
}
