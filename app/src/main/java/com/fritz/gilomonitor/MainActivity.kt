package com.fritz.gilomonitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fritz.gilomonitor.data.RepositoryStore
import com.fritz.gilomonitor.sync.SyncScheduler

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GitMonTheme { Dashboard() } }
    }
}

@Composable
private fun GitMonTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF70E1B5),
        background = androidx.compose.ui.graphics.Color(0xFF10151D),
        surface = androidx.compose.ui.graphics.Color(0xFF1A222D)
    ), content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dashboard() {
    val context = LocalContext.current
    var repositories by remember { mutableStateOf(RepositoryStore.all(context)) }
    var adding by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    fun reload() { repositories = RepositoryStore.all(context) }
    Scaffold(
        topBar = { TopAppBar(title = { Column {
            Text("GitMon")
            Text("Universal GitHub build monitor", style = MaterialTheme.typography.labelSmall)
        } }, actions = { IconButton(onClick = { SyncScheduler.refresh(context); message = "Sync queued" }) {
            Icon(Icons.Default.Refresh, contentDescription = "Synchronize now")
        } }) },
        floatingActionButton = { FloatingActionButton(onClick = { adding = true }) {
            Icon(Icons.Default.Add, contentDescription = "Add repository")
        } }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            val states = repositories.map { RepositoryStore.state(context, it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("Repositories", repositories.size.toString(), Modifier.weight(1f))
                MetricCard("Running", states.count { it == "BUILDING" }.toString(), Modifier.weight(1f))
                MetricCard("Failed", states.count { it == "FAILED" }.toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(24.dp))
            Text("Monitored repositories", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            if (repositories.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Nothing monitored yet", style = MaterialTheme.typography.titleMedium)
                    Text("Add any public GitHub repository to begin.")
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { adding = true }) { Text("Add repository") }
                }
            } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(repositories, key = { it }) { name ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.titleMedium)
                                Text(RepositoryStore.state(context, name).replace('_', ' '),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { RepositoryStore.remove(context, name); reload() }) { Text("Remove") }
                        }
                    }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
        }
    }
    if (adding) AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("Add repository") },
        text = { OutlinedTextField(input, { input = it }, label = { Text("owner/repository or GitHub URL") }) },
        confirmButton = { TextButton(onClick = {
            val added = RepositoryStore.add(context, input)
            message = if (added) "Repository added" else "Invalid or duplicate repository"
            if (added) { reload(); SyncScheduler.refresh(context); adding = false; input = "" }
        }) { Text("Add") } },
        dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
    )
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier) {
    Card(modifier) { Column(Modifier.padding(12.dp)) {
        Text(value, style = MaterialTheme.typography.headlineMedium)
        Text(label, style = MaterialTheme.typography.labelSmall)
    } }
}
