package ai.nolee.notetaker.network

/** Tencent caps 1:N groups at 20 IDs, so Nolee owns five shards for a 100-person pool. */
internal object VoiceprintGroupPool {
    const val GROUP_CAPACITY=20
    const val TOTAL_CAPACITY=100
    private val suffixes=listOf("","_two","_three","_four","_five")

    fun groups(base:String):List<String>{
        val clean=base.trim();if(clean.isBlank())return emptyList()
        return suffixes.map{clean+it}
    }

    fun enrollmentGroup(base:String,existing:Set<String>,counts:Map<String,Int>):String?=
        groups(base).firstOrNull{it !in existing||(counts[it]?:0)<GROUP_CAPACITY}
}
