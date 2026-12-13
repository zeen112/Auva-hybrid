package com.music.bitchord.ui.screens.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.social.TasteMatchResult
import com.music.bitchord.data.social.TasteMatchStore
import com.music.bitchord.data.social.TastePeer
import com.music.bitchord.data.social.TasteProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TasteMatchScreen(contentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf(TasteProfile()) }
    var peers by remember { mutableStateOf<List<TastePeer>>(emptyList()) }
    var matches by remember { mutableStateOf<List<TasteMatchResult>>(emptyList()) }
    var importText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var countryFilter by remember { mutableStateOf("Semua") }
    var cityFilter by remember { mutableStateOf("Semua") }
    var genreFilter by remember { mutableStateOf("Semua") }
    var minScore by remember { mutableStateOf(40) }

    fun refreshMatches(current: TasteProfile, source: List<TastePeer>) {
        matches = TasteMatchStore.match(current, source)
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            val p = TasteMatchStore.loadProfile(context)
            val existing = TasteMatchStore.loadPeers(context)
            p to existing
        }
        profile = loaded.first
        peers = loaded.second
        refreshMatches(loaded.first, loaded.second)
    }

    val countries = listOf("Semua") + peers.map { it.country }.filter { it.isNotBlank() }.distinct().sorted()
    val cities = listOf("Semua") + peers.filter { countryFilter == "Semua" || it.country == countryFilter }
        .map { it.city }.filter { it.isNotBlank() }.distinct().sorted()
    val genres = listOf("Semua") + peers.flatMap { it.topGenres }.map { it.trim() }.filter { it.isNotBlank() }.distinct().sorted()

    val filtered = matches.filter { result ->
        val p = result.peer
        (countryFilter == "Semua" || p.country == countryFilter) &&
            (cityFilter == "Semua" || p.city == cityFilter) &&
            (genreFilter == "Semua" || p.topGenres.any { it.equals(genreFilter, ignoreCase = true) }) &&
            result.score >= minScore
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pencocokan Selera", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Lokal-first. Profil selera dibentuk dari riwayat dengar di perangkat ini. Lokasi presisi tidak disimpan.", style = MaterialTheme.typography.bodySmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Ikut pencocokan (opt-in)")
                    Switch(checked = profile.optedIn, onCheckedChange = {
                        profile = profile.copy(optedIn = it)
                        TasteMatchStore.saveProfile(context, profile)
                        refreshMatches(profile, peers)
                    })
                }
                OutlinedTextField(
                    value = profile.userName,
                    onValueChange = { profile = profile.copy(userName = it) },
                    label = { Text("Nama tampilan") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = profile.country,
                    onValueChange = { profile = profile.copy(country = it) },
                    label = { Text("Negara") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Tampilkan kota (kasar)")
                    Switch(checked = profile.shareLocation, onCheckedChange = {
                        profile = profile.copy(shareLocation = it)
                        if (!it) profile = profile.copy(city = "")
                        TasteMatchStore.saveProfile(context, profile)
                    })
                }
                if (profile.shareLocation) {
                    OutlinedTextField(
                        value = profile.city,
                        onValueChange = { profile = profile.copy(city = it) },
                        label = { Text("Kota / area kasar") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            status = "Menyusun profil dari statistik dengar..."
                            val built = withContext(Dispatchers.IO) { TasteMatchStore.buildLocalProfile(profile) }
                            profile = built
                            TasteMatchStore.saveProfile(context, built)
                            refreshMatches(built, peers)
                            status = "Profil selera diperbarui dari ListeningStats."
                        }
                    }) { Text("Ambil selera lokal") }
                    OutlinedButton(onClick = {
                        TasteMatchStore.saveProfile(context, profile)
                        refreshMatches(profile, peers)
                        status = "Profil disimpan."
                    }) { Text("Simpan") }
                }
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
            }
        }

        item {
            Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Profil selera kamu", fontWeight = FontWeight.SemiBold)
                    Text("Artis: ${profile.topArtists.take(5).joinToString().ifBlank { "-" }}", style = MaterialTheme.typography.bodySmall)
                    Text("Genre: ${profile.topGenres.take(5).joinToString().ifBlank { "-" }}", style = MaterialTheme.typography.bodySmall)
                    Text("Lagu: ${profile.topSongs.take(3).joinToString().ifBlank { "-" }}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Data orang lain (lokal)", fontWeight = FontWeight.SemiBold)
                Text("Impor JSON array profil contoh/lokal. Tidak ada server.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    label = { Text("Tempel JSON peer di sini") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { TasteMatchStore.importPeersJson(context, importText) }
                            peers = withContext(Dispatchers.IO) { TasteMatchStore.loadPeers(context) }
                            refreshMatches(profile, peers)
                            status = if (result.second == null) "Impor ${result.first} profil." else "Gagal impor: ${result.second}"
                        }
                    }) { Text("Impor JSON") }
                    OutlinedButton(onClick = {
                        scope.launch {
                            peers = withContext(Dispatchers.IO) { TasteMatchStore.ensureSamplePeers(context) }
                            refreshMatches(profile, peers)
                            status = "Contoh lokal dimuat."
                        }
                    }) { Text("Muat contoh") }
                }
            }
        }

        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Filter", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = minScore == 0, onClick = { minScore = 0; refreshMatches(profile, peers) }, label = { Text("Semua skor") })
                    FilterChip(selected = minScore == 40, onClick = { minScore = 40; refreshMatches(profile, peers) }, label = { Text(">=40") })
                    FilterChip(selected = minScore == 70, onClick = { minScore = 70; refreshMatches(profile, peers) }, label = { Text(">=70") })
                }
                Text("Negara: $countryFilter | Kota: $cityFilter | Genre: $genreFilter", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        countryFilter = "Semua"; cityFilter = "Semua"; genreFilter = "Semua"
                    }) { Text("Reset filter") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    countries.take(4).forEach { c ->
                        FilterChip(selected = countryFilter == c, onClick = { countryFilter = c; if (c == "Semua") cityFilter = "Semua" }, label = { Text(c) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    genres.take(4).forEach { g ->
                        FilterChip(selected = genreFilter == g, onClick = { genreFilter = g }, label = { Text(g) })
                    }
                }
            }
        }

        if (!profile.optedIn) {
            item {
                Text(
                    "Aktifkan opt-in untuk melihat kecocokan. Data tetap di perangkat kecuali kamu ekspor manual.",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else if (filtered.isEmpty()) {
            item {
                Text("Belum ada kecocokan. Muat contoh atau impor JSON lokal.", modifier = Modifier.padding(horizontal = 16.dp))
            }
        } else {
            items(filtered, key = { it.peer.id }) { result ->
                MatchCard(result = result, showCity = result.peer.city.isNotBlank())
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun MatchCard(result: TasteMatchResult, showCity: Boolean) {
    Card(modifier = Modifier.padding(horizontal = 16.dp)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(result.peer.name, fontWeight = FontWeight.SemiBold)
                Text("${result.score}%", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
            val place = listOfNotNull(result.peer.country.takeIf { it.isNotBlank() }, result.peer.city.takeIf { showCity && it.isNotBlank() }).joinToString(" / ")
            Text(if (place.isBlank()) "Lokasi tidak dibagikan" else place, style = MaterialTheme.typography.bodySmall)
            Text("Artis sama: ${result.sharedArtists.joinToString().ifBlank { "-" }}", style = MaterialTheme.typography.bodySmall)
            Text("Genre sama: ${result.sharedGenres.joinToString().ifBlank { "-" }}", style = MaterialTheme.typography.bodySmall)
            Text("Jaccard ${(result.jaccard * 100).toInt()}% • Cosine ${(result.cosine * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
        }
    }
}
