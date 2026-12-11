package ar.edu.dai.robotmonitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ar.edu.dai.robotmonitor.local.RobotEntity

class MainActivity : ComponentActivity() {

    private val viewModel: RobotViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF174C72)
                )
            ) {
                val state by viewModel.uiState.collectAsStateWithLifecycle()

                RobotScreen(
                    state = state,
                    onActualizar = viewModel::actualizar,
                    onFiltro = viewModel::cambiarFiltro,
                    onBusqueda = viewModel::cambiarBusqueda,
                    onOperation = viewModel::solicitarOperacion,
                    onConsultarOperador = viewModel::consultarOperador
                )
            }
        }
    }
}

@Composable
fun RobotScreen(
    state: RobotUiState,
    onActualizar: () -> Unit,
    onFiltro: (Boolean) -> Unit,
    onBusqueda: (String) -> Unit,
    onOperation: (String) -> Unit,
    onConsultarOperador: () -> Unit
) {
    val visible = state.robotsVisibles

    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    "Robot Operations Monitor",
                    style = MaterialTheme.typography.headlineSmall
                )

                Text(
                    "DAI · Monitor de flota",
                    style = MaterialTheme.typography.labelMedium
                )
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            "Operador",
                            style = MaterialTheme.typography.titleSmall
                        )

                        OutlinedButton(
                            onClick = onConsultarOperador,
                            enabled = !state.operatorLoading
                        ) {
                            Text("Consultar operador")
                        }

                        if (state.operatorLoading) {
                            LinearProgressIndicator(
                                Modifier.fillMaxWidth()
                            )
                        }

                        Text(
                            state.operatorMessage,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = state.busqueda,
                    onValueChange = onBusqueda,
                    label = { Text("Buscar por nombre o ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Solo robots críticos",
                        modifier = Modifier.weight(1f)
                    )

                    Switch(
                        checked = state.soloCriticos,
                        onCheckedChange = onFiltro
                    )
                }
            }

            item {
                Button(
                    onClick = onActualizar,
                    enabled = !state.cargando,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Actualizar")
                }

                if (state.cargando || !state.localCargado) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth()
                    )
                }

                Text(
                    state.mensajeFlota,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            "Resultado de solicitudes",
                            style = MaterialTheme.typography.titleSmall
                        )

                        if (state.operaciones.isEmpty()) {
                            Text("Sin solicitudes")
                        }

                        state.operaciones.forEach { (id, resultado) ->
                            Text(
                                "$id · ${resultado.estado.name}",
                                style = MaterialTheme.typography.labelLarge
                            )

                            Text(
                                resultado.mensaje,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        if (state.avisoOperacion.isNotEmpty()) {
                            Text(
                                state.avisoOperacion,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    "Robots: ${visible.size}",
                    style = MaterialTheme.typography.titleMedium
                )

                if (visible.isEmpty() && state.robots.isNotEmpty()) {
                    Text("No hay robots que coincidan con el filtro.")
                }
            }

            items(visible, key = { it.id }) { robot ->
                RobotCard(
                    robot = robot,
                    antiguedad = state.antiguedad(robot),
                    motivoBloqueo = state.motivoBloqueo(robot),
                    onOperation = { onOperation(robot.id) }
                )
            }
        }
    }
}

@Composable
private fun RobotCard(
    robot: RobotEntity,
    antiguedad: Long,
    motivoBloqueo: String?,
    onOperation: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                "${robot.id} · ${robot.name}",
                style = MaterialTheme.typography.titleMedium
            )

            Text("Sector: ${robot.sector}")

            Text(
                "Batería: ${robot.battery}% · Estado: ${robot.status}"
            )

            LinearProgressIndicator(
                progress = { (robot.battery / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )

            val segundos = antiguedad / 1000L

            Text(
                "Antigüedad: ${segundos}s" +
                        if (antiguedad > 30_000L) " · Vencida" else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (antiguedad > 30_000L) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )

            Button(
                onClick = onOperation,
                enabled = motivoBloqueo == null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Solicitar operación")
            }

            if (motivoBloqueo != null) {
                Text(
                    motivoBloqueo,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}