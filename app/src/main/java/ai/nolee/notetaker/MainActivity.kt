package ai.nolee.notetaker

import android.Manifest
import android.content.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import ai.nolee.notetaker.model.RuntimeState
import ai.nolee.notetaker.model.SessionStore
import ai.nolee.notetaker.model.VoiceReviewStore
import ai.nolee.notetaker.model.OwnerProfileStore
import ai.nolee.notetaker.model.NotetakerPreferences
import ai.nolee.notetaker.model.ScreenRotation
import ai.nolee.notetaker.model.ProcessingQueueStore
import ai.nolee.notetaker.model.VoicePersonStore
import ai.nolee.notetaker.pipeline.SessionWorkScheduler
import ai.nolee.notetaker.pipeline.UtteranceIndex
import ai.nolee.notetaker.pipeline.VoiceIdentitySync
import ai.nolee.notetaker.network.TencentVoiceprintClient
import ai.nolee.notetaker.network.GitHubClient
import ai.nolee.notetaker.recording.RecordingService
import ai.nolee.notetaker.recording.AutoRecordingService
import ai.nolee.notetaker.talk.VoiceTurnController
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import ai.nolee.notetaker.ui.WatchFaceSurface
import ai.nolee.notetaker.ui.CompanionFontStore
import ai.nolee.notetaker.ui.noleeTypography
import ai.nolee.notetaker.validation.AppDiagnostics
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity:ComponentActivity(){
    private val permission=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){}
    private var fontThemeId by mutableStateOf("regular")
    private val sideButtonHandler=Handler(Looper.getMainLooper())
    private var pendingWatchSidePresses=0
    private val commitWatchSidePress=Runnable{
        val presses=pendingWatchSidePresses
        pendingWatchSidePresses=0
        if(presses>=2&&!RuntimeState.settingsOpen.value){
            NotetakerPreferences.invert(this)
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(25,VibrationEffect.DEFAULT_AMPLITUDE))
        }else if(presses==1&&!RuntimeState.settingsOpen.value&&RuntimeState.onboardingComplete.value&&!RuntimeState.resetInProgress.value){
            if(RuntimeState.autoRecordEnabled.value)RuntimeState.status.value="Auto record is on"
            else toggleRecording(this,RuntimeState.recording.value)
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        fontThemeId=CompanionFontStore.read(this)
        NotetakerPreferences.load(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        hideSystemBars()
        val permissions=mutableListOf(Manifest.permission.RECORD_AUDIO)
        if(android.os.Build.VERSION.SDK_INT>=33)permissions+=Manifest.permission.POST_NOTIFICATIONS
        permission.launch(permissions.toTypedArray())
        setContent{NotetakerApp(fontThemeId)}
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent);setIntent(intent)
        fontThemeId=CompanionFontStore.read(this)
    }
    override fun onResume(){super.onResume();fontThemeId=CompanionFontStore.read(this);hideSystemBars()}
    override fun onWindowFocusChanged(hasFocus:Boolean){super.onWindowFocusChanged(hasFocus);if(hasFocus)hideSystemBars()}
    override fun onDestroy(){sideButtonHandler.removeCallbacks(commitWatchSidePress);super.onDestroy()}
    private fun hideSystemBars(){
        WindowInsetsControllerCompat(window,window.decorView).apply{
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility=(View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean{
        if(event.keyCode==KeyEvent.KEYCODE_F9){
            if(event.action==KeyEvent.ACTION_DOWN&&event.repeatCount==0){
                if(!RuntimeState.settingsOpen.value){
                    pendingWatchSidePresses++
                    sideButtonHandler.removeCallbacks(commitWatchSidePress)
                    sideButtonHandler.postDelayed(commitWatchSidePress,SIDE_DOUBLE_PRESS_MS)
                }
            }
            return true
        }
        // Camera lid long touch, ~2s, arrives as ONE discrete KEYCODE_F6. The firmware does the
        // hold classification, so the app must not time it: the Android key-down/key-up pulse is
        // instantaneous and measuring it would reject every real hold. See the physical-input
        // table in Nolee_Provisioning/new_device_setup/assets/AGENTS.md, which also maps a plain
        // tap to F2 and a vendor double touch to F5 - neither of which should open Settings.
        if(event.keyCode==KeyEvent.KEYCODE_F6){
            if(event.action==KeyEvent.ACTION_DOWN&&event.repeatCount==0)RuntimeState.openSettings.value++
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private companion object{const val SIDE_DOUBLE_PRESS_MS=300L}
}

@Composable fun NotetakerApp(fontThemeId:String="regular"){
    var settingsOpen by remember{mutableStateOf(false)};var talking by remember{mutableStateOf(false)};var appLoaded by remember{mutableStateOf(false)};val recording by RuntimeState.recording.collectAsState();val autoRecord by RuntimeState.autoRecordEnabled.collectAsState();val rotation by RuntimeState.rotation.collectAsState();val theme by RuntimeState.theme.collectAsState();val inverted by RuntimeState.inverted.collectAsState();val talkEnabled by RuntimeState.talkEnabled.collectAsState();val onboardingComplete by RuntimeState.onboardingComplete.collectAsState();val resetInProgress by RuntimeState.resetInProgress.collectAsState();val status by RuntimeState.status.collectAsState();val reply by RuntimeState.chatReply.collectAsState();val sources by RuntimeState.talkSources.collectAsState();val context=LocalContext.current;val haptics=LocalHapticFeedback.current;val talkController=remember{VoiceTurnController(context.applicationContext)}
    BackHandler(enabled=!settingsOpen){ if(reply.isNotBlank()) talkController.dismissOverlay() }
    LaunchedEffect(settingsOpen){RuntimeState.settingsOpen.value=settingsOpen}
    val density = LocalDensity.current
    LaunchedEffect(rotation) {
        (context as? android.app.Activity)?.requestedOrientation = rotation.orientation
    }
    LaunchedEffect(Unit){
        NotetakerPreferences.load(context);if(!ProviderConfig.voice)RuntimeState.onboardingComplete.value=true;ProcessingQueueStore.load(context);VoicePersonStore.load(context);VoiceReviewStore.load(context);RuntimeState.ownerProfile.value=OwnerProfileStore.load(context)
        // A reinstall or local reset keeps its Tencent enrolment; adopt it rather than asking
        // the wearer to read the three sentences again. Runs before appLoaded so onboarding
        // is never shown to someone who is in fact already enrolled.
        if(ProviderConfig.voice)runCatching{VoiceIdentitySync.restoreOwner(context.applicationContext)}.onFailure{AppDiagnostics.error("voice_identity_restore",it)}
        appLoaded=true;if(RuntimeState.onboardingComplete.value&&RuntimeState.autoRecordEnabled.value)AutoRecordingService.resume(context)
        if(ProviderConfig.voice)launch{VoicePersonStore.refreshCapacity(context)}
        launch{SessionStore.load(context);runCatching{val index=UtteranceIndex(context.applicationContext);try{index.backfill()}finally{index.close()}}.onFailure{AppDiagnostics.error("utterance_index_backfill",it)}}
        SessionWorkScheduler.enqueuePending(context.applicationContext)
        if(ProviderConfig.TENCENT_SECRET_ID.isNotBlank())runCatching{TencentVoiceprintClient().listGroups()}.onFailure{AppDiagnostics.error("voice_id_startup",it);RuntimeState.status.value="Voice ID error: ${it.message}"}
    }
    LaunchedEffect(status){if(status.startsWith("Talk off")){delay(3000);RuntimeState.status.value="Ready"}}
    LaunchedEffect(onboardingComplete){if(appLoaded&&onboardingComplete&&RuntimeState.autoRecordEnabled.value)AutoRecordingService.resume(context)}
    val lidTaps by RuntimeState.openSettings.collectAsState()
    LaunchedEffect(lidTaps){
        if(lidTaps>0&&appLoaded&&onboardingComplete&&!resetInProgress&&!settingsOpen){
            haptics.performHapticFeedback(HapticFeedbackType.LongPress);settingsOpen=true
        }
    }

    val noleeBg = if(inverted) theme.alternate else theme.paper
    val ink = if(inverted) theme.alternateInk else theme.ink
    val scheme = darkColorScheme(
        background=noleeBg, surface=if(theme.press) (if(inverted) theme.paper else theme.alternate) else lerp(noleeBg,ink,.055f), onSurface=ink, onBackground=ink,
        surfaceVariant=lerp(noleeBg,ink,.16f), onSurfaceVariant=if(theme.press) theme.detail else lerp(noleeBg,ink,.78f),
        error=if(noleeBg.luminance() > .35f) Color(0xFF8B1623) else Color(0xFFFFB4AB),
        primary=ink, onPrimary=noleeBg, secondary=ink, outline=if(theme.press) ink else lerp(noleeBg,ink,.5f))
    val language by RuntimeState.language.collectAsState()
    androidx.compose.runtime.CompositionLocalProvider(LocalLanguage provides language) {
    MaterialTheme(colorScheme=scheme,typography=noleeTypography(fontThemeId)){
        Box(Modifier.fillMaxSize().background(noleeBg)){
            val faceStatus = when {
                recording || talking -> watchFaceStatus(recording,talking,status)
                status.startsWith("Talk off") -> "talk off · settings"
                status.startsWith("Talk:") -> status.removePrefix("Talk:")
                autoRecord && !RuntimeState.processing.value -> "auto record is on"
                else -> watchFaceStatus(recording,talking,status)
            }
            WatchFaceSurface(theme=theme, inverted=inverted, statusText=language.face(faceStatus),talkActive=talking,modifier=Modifier.fillMaxSize())
            val gesture=if(!settingsOpen&&onboardingComplete&&!resetInProgress)Modifier.pointerInput(autoRecord,talkEnabled){detectTapGestures(onPress={press->
                val settingsPress=press.x in (39f*density.density)..(91f*density.density)&&press.y in (18f*density.density)..(70f*density.density)
                val released=withTimeoutOrNull(300L){tryAwaitRelease()}
                when {
                    released == false -> Unit
                    released == true && settingsPress -> settingsOpen=true
                    released == true -> if(autoRecord) RuntimeState.status.value="Auto record is on"
                        else toggleRecording(context,RuntimeState.recording.value)
                    !talkEnabled -> {
                        RuntimeState.status.value="Talk off · Settings"
                        tryAwaitRelease()
                    }
                    else -> {
                        RuntimeState.chatReply.value=""
                        RuntimeState.talkSources.value=emptyList()
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        talking=true
                        var started=false
                        try {
                            if(autoRecord) {
                                AutoRecordingService.pause(context)
                                delay(200)
                            } else if(RuntimeState.recording.value) {
                                toggleRecording(context,true)
                                delay(250)
                            }
                            talkController.start()
                            started=true
                            talkStartedVibration(context)
                            tryAwaitRelease()
                        } finally {
                            if(started) talkController.stop()
                            else if(autoRecord) AutoRecordingService.resume(context)
                            talking=false
                        }
                    }
                }
            })}else Modifier
            Box(Modifier.fillMaxSize().then(gesture))
            if(settingsOpen)SettingsScreen(Modifier.align(Alignment.Center),onExit={settingsOpen=false})
            if(!settingsOpen&&reply.isNotBlank())TalkResponseOverlay(reply=reply,sources=sources,onDismiss={talkController.dismissOverlay()},modifier=Modifier.align(Alignment.Center))
            if(resetInProgress)ResetProgressScreen(Modifier.fillMaxSize()) else if(appLoaded&&!onboardingComplete)OwnerOnboarding(Modifier.fillMaxSize())

        }
    }
    }
}

/** How long the lid must read "open" before Settings opens. Long enough not to fire on a glance. */
private const val LID_HOLD_MS=1_500L
private const val LID_POLL_MS=250L


@Composable private fun ResetProgressScreen(modifier:Modifier=Modifier){Box(modifier.background(MaterialTheme.colorScheme.background),contentAlignment=Alignment.Center){Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){CircularProgressIndicator(color=MaterialTheme.colorScheme.onBackground,modifier=Modifier.size(34.dp));Text(ui("Resetting Nolee…"),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.titleSmall);Text(ui("Please keep the app open"),color=MaterialTheme.colorScheme.outline,style=MaterialTheme.typography.bodySmall)}}}

@Composable private fun TalkResponseOverlay(reply:String,sources:List<String>,onDismiss:()->Unit,modifier:Modifier=Modifier){
    val scroll=rememberScrollState();LaunchedEffect(reply){scroll.scrollTo(0)}
    Column(modifier.fillMaxWidth(.86f).heightIn(max=285.dp).background(MaterialTheme.colorScheme.background.copy(alpha=.96f),RoundedCornerShape(16.dp)).padding(11.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){IconButton(onClick=onDismiss,modifier=Modifier.size(38.dp)){Text("×",color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.titleMedium)}}
        val state by RuntimeState.status.collectAsState()
        if(state=="Talk: no audio" || state.startsWith("Playback failed")) Text(ui("Audio unavailable"),color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
        Text(reply,color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.fillMaxWidth().heightIn(max=155.dp).verticalScroll(scroll))
        sources.take(3).forEach{name->Text(name,maxLines=1,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)}
    }
}

private fun talkStartedVibration(context:Context){
    val vibrator=context.getSystemService(Vibrator::class.java)
    vibrator?.vibrate(VibrationEffect.createOneShot(90,VibrationEffect.DEFAULT_AMPLITUDE))
}

private fun compactStatus(status:String)=when{
    Regex("(?i)error|failed|failure|paused|missing|unavailable|could not").containsMatchIn(status)->"Error · check logs"
    status.startsWith("Offline",true)->"Offline · queued"
    status.startsWith("Transcribing",true)->"Transcribing"
    status.startsWith("Summarising",true)->"Summarising"
    status.startsWith("Synthesising",true)->"Synthesising"
    status.startsWith("Asking",true)->"Asking Nolee AI"
    status.startsWith("Searching",true)->"Searching"
    status.startsWith("Answering",true)->"Answering"
    status.startsWith("Processing",true)->"Processing"
    status.startsWith("Owner voice sample",true)->"Voice sample saved"
    status.startsWith("Saved",true)->"Saved · queued"
    status.length>24->status.take(21).trimEnd()+"…"
    else->status
}

private fun watchFaceStatus(recording:Boolean,talking:Boolean,status:String):String?=when{
    talking->"listening..."
    recording->"recording..."
    status.equals("Ready",true)||status.equals("Idle",true)||status.startsWith("Saved",true)->null
    status.startsWith("Starting recording",true)->"recording..."
    status.startsWith("Stopping recording",true)||status.startsWith("Finalising recording",true)->"saving..."
    else->compactStatus(status).lowercase().trimEnd('.','…')+"..."
}

private fun toggleRecording(context:Context,recording:Boolean){
    if(recording){
        RuntimeState.recording.value=false
        RuntimeState.status.value="Stopping recording"
    }else{
        RuntimeState.status.value="Starting recording"
    }
    val intent=Intent(context,RecordingService::class.java).setAction(if(recording)RecordingService.ACTION_STOP else RecordingService.ACTION_START)
    if(recording)context.startService(intent)else ContextCompat.startForegroundService(context,intent)
}
