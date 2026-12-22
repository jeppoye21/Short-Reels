version = 1

cloudstream {
    language = "en"
    description = "DramaBox unlocked episodes via DramaFren"
    authors = listOf("Jeppoye")
    status = 1 // Ok
    tvTypes = listOf("AsianDrama", "TvSeries")
    iconUrl = "https://hwztchapter.dramaboxdb.com/data/cppartner/4x2/42x0/420x0/42000036906/42000036906.jpg"
}

dependencies {
    compileOnly("com.github.recloudstream:cloudstream:-SNAPSHOT")
    compileOnly("com.github.Blatzar:NiceHttp:0.4.11")
    compileOnly("org.jspecify:jspecify:1.0.0")
}
