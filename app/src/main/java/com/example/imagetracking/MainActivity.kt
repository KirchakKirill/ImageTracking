package com.example.imagetracking

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.imagetracking.ui.theme.ImageTrackingTheme
import com.google.ar.core.AugmentedImage
import com.google.ar.core.AugmentedImage.TrackingMethod
import com.google.ar.core.TrackingState
import dev.romainguy.kotlin.math.Float3
import dev.romainguy.kotlin.math.Quaternion
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.node.ModelNode
import io.github.sceneview.rememberModelInstance
import io.github.sceneview.rememberOnGestureListener

private const val SHUTTLE_MODEL_PATH = "models/Space_Shuttle.glb"
private const val MARKER_PHYSICAL_WIDTH_METERS = 0.225f

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ImageTrackingTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MainScreen(modifier = Modifier.padding(innerPadding), this.applicationContext)
                }
            }
        }
    }
}

@Composable
private fun MainScreen(modifier: Modifier = Modifier, appCntext: Context) {
    val augmentedImageDatabaseProvider = remember { AugmentedImageDatabaseProvider() }
    val imageConverter = remember { ImageConverter() }
    val context = LocalContext.current
    val imageModel = remember { mutableStateOf<ImageModel?>(null) }
    val isLoading = remember { mutableStateOf(false) }
    val errorMessage = remember { mutableStateOf<String?>(null) }
    val trackedImages = remember { mutableStateOf<List<AugmentedImage>>(emptyList()) }
    val isImageInFocus = remember { mutableStateOf(false) }
    val selectedModel = remember { mutableStateOf<ModelNode?>(null) }
    val interactionMessage = remember { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        isLoading.value = false
        if (uri == null) {
            return@rememberLauncherForActivityResult
        }

        runCatching { imageConverter.convertImageUriToBitmap(context, uri) }
            .onSuccess { bitmap ->
                imageModel.value = ImageModel(
                    name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank)
                        ?: appCntext.getString(R.string.selected_image),
                    bitmap = bitmap,
                    imageWithInMeters = MARKER_PHYSICAL_WIDTH_METERS
                )
                trackedImages.value = emptyList()
                selectedModel.value = null
                interactionMessage.value = null
                errorMessage.value = null
            }
            .onFailure { error ->
                errorMessage.value = error.message
                    ?: appCntext.getString(R.string.image_read_error)
            }
    }

    val image = imageModel.value
    if (image == null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Button(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp),
                enabled = !isLoading.value,
                onClick = {
                    isLoading.value = true
                    launcher.launch(arrayOf("image/*"))
                }
            ) {
                Text(appCntext.getString(if (isLoading.value) R.string.loading else R.string.choose_image))
            }
            errorMessage.value?.let { message ->
                Text(
                    text = message,
                    modifier = Modifier.padding(top = 12.dp),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    } else {
        Box(modifier = modifier.fillMaxSize()) {
            ARSceneView(
                modifier = Modifier.fillMaxSize(),
                sessionConfiguration = { session, config ->
                    config.augmentedImageDatabase =
                        augmentedImageDatabaseProvider.createForSession(session, image)
                },
                onSessionUpdated = { session, _ ->
                    val sessionImages = session
                        .getAllTrackables(AugmentedImage::class.java)
                        .toList()

                    val knownImages = (trackedImages.value + sessionImages)
                        .filter { it.trackingState != TrackingState.STOPPED }
                        .distinct()
                    if (knownImages.toSet() != trackedImages.value.toSet()) {
                        trackedImages.value = knownImages
                    }

                    val hasFocusedImage = sessionImages.any {
                        it.trackingState == TrackingState.TRACKING &&
                            it.trackingMethod == TrackingMethod.FULL_TRACKING
                    }
                    if (isImageInFocus.value != hasFocusedImage) {
                        isImageInFocus.value = hasFocusedImage
                        if (!hasFocusedImage) {
                            selectedModel.value = null
                            interactionMessage.value = null
                        }
                    }
                },
                onGestureListener = rememberOnGestureListener(
                    onSingleTapConfirmed = { _, node ->
                        if (node is ModelNode) {
                            selectedModel.value = node
                            node.scale *= 1.15f
                            interactionMessage.value = appCntext.getString(R.string.model_enlarged)
                        } else {
                            selectedModel.value = null
                        }
                    },
                    onRotate = { detector, _, _ ->
                        selectedModel.value?.let { node ->
                            val upAxis = Float3(y = 1f)
                            val deltaRotation = Quaternion.fromAxisAngle(
                                upAxis,
                                -detector.rotation * 0.55f
                            )
                            node.quaternion *= deltaRotation
                        }
                    },
                    onScale = { detector, _, _ ->
                        selectedModel.value?.let { node ->
                            val scaleFactor = 1f + (detector.scaleFactor - 1f) * 0.1f
                            node.scale *= scaleFactor
                        }
                    }
                )
            ) {
                val modelInstance = rememberModelInstance(modelLoader, SHUTTLE_MODEL_PATH)
                trackedImages.value.forEach { augmentedImage ->
                    AugmentedImageNode(
                        augmentedImage = augmentedImage,
                        visibleTrackingMethods = setOf(TrackingMethod.FULL_TRACKING)
                    ) {
                        modelInstance?.let { instance ->
                            ModelNode(modelInstance = instance, scaleToUnits = 0.2f)
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = if (isImageInFocus.value) {
                            appCntext.getString(R.string.marker_in_focus)
                        } else {
                            appCntext.getString(R.string.searching_for_marker)
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }
}
