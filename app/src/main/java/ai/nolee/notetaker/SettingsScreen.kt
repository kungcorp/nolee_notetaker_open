package ai.nolee.notetaker

import android.app.ActivityManager
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.nolee.notetaker.audio.VoiceSamplePlayer
import ai.nolee.notetaker.model.*
import ai.nolee.notetaker.network.NoleeTalkClient
import ai.nolee.notetaker.network.TencentVoiceprintClient
import ai.nolee.notetaker.ui.FaceTheme
import ai.nolee.notetaker.platform.NoleeLauncher
import ai.nolee.notetaker.recording.OwnerVoiceEnrollment
import ai.nolee.notetaker.recording.AutoRecordingService
import ai.nolee.notetaker.recording.RecordingService
import ai.nolee.notetaker.ui.NoleeMonoFamily
import ai.nolee.notetaker.validation.AppDiagnostics
import ai.nolee.notetaker.validation.DiagnosticError
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class SettingsPage { HOME, QUEUE, OWNER, PEOPLE, SYSTEM, LANGUAGE, COLORS, RECORDINGS, RESET, ERRORS, NOLEE_AI, NOLEE_AI_VOICE }
private val settingsTime = DateTimeFormatter.ofPattern("MMM d, HH:mm",java.util.Locale.ENGLISH)
private val chineseTime = DateTimeFormatter.ofPattern("M月d日 HH:mm",java.util.Locale.CHINA)
@Composable private fun settingTime(ms:Long)=Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(if(LocalLanguage.current==UiLanguage.CHINESE) chineseTime else settingsTime)

private val clockTime = DateTimeFormatter.ofPattern("HH:mm",java.util.Locale.ROOT)

@Composable private fun sessionRange(start:Long,end:Long):String {
    val zone = ZoneId.systemDefault()
    val from = Instant.ofEpochMilli(start).atZone(zone)
    val to = Instant.ofEpochMilli(end).atZone(zone)
    return if (from.toLocalDate()==to.toLocalDate()) settingTime(start)+"–"+to.format(clockTime)
        else settingTime(start)+" → "+settingTime(end)
}

@Composable internal fun OwnerOnboarding(modifier:Modifier=Modifier){
    val context=LocalContext.current;val profile by RuntimeState.ownerProfile.collectAsState();val scope=rememberCoroutineScope();var name by remember(profile.name){mutableStateOf(profile.name)};var enrolling by remember{mutableStateOf(false)};val sample=profile.samples.coerceIn(0,2)
    var device by remember{mutableStateOf(VocabularyStore.deviceName(context))}
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal=34.dp,vertical=16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp),horizontalAlignment=Alignment.CenterHorizontally){
        val language = LocalLanguage.current
        TextButton({NotetakerPreferences.setLanguage(context,if(language==UiLanguage.ENGLISH) UiLanguage.CHINESE else UiLanguage.ENGLISH)}) {
            Text(ui("简体中文","English"))
        }
        Text(ui("Teach Nolee your voice"),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.titleMedium)
        Muted(ui("This helps Nolee distinguish you from other speakers. You can skip and do it later in Settings."))
        OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(ui("Your name"))},colors=fieldColors())
        OutlinedTextField(device,{device=it;VocabularyStore.setDeviceName(context,it)},Modifier.fillMaxWidth(),singleLine=true,
            label={Text(ui("Name this device"))},placeholder={Text(ui("Wrist, desk, spare…"))},colors=fieldColors())
        Muted(ui("Sessions record which device heard them. Left blank they fall back to ${SessionIds.deviceLabel(context)}.","每条录音都会标明设备名称。留空时使用「${SessionIds.deviceLabel(context)}」。"))
        CardBlock{MonoMuted(ui("SAMPLE ${profile.samples.coerceAtMost(2)+1} OF 3","第 ${profile.samples.coerceAtMost(2)+1} 段，共 3 段"));Text(ui(OwnerVoiceEnrollment.sentences[sample]),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.bodyMedium)}
        Button(onClick={scope.launch{enrolling=true;runCatching{OwnerVoiceEnrollment.captureAndEnroll(context.applicationContext,name)}.onSuccess{updated->if(updated.samples>=3)NotetakerPreferences.completeOnboarding(context)}.onFailure{RuntimeState.status.value="Owner enrollment failed: ${it.message}"};enrolling=false}},enabled=name.isNotBlank()&&!enrolling,modifier=Modifier.fillMaxWidth()){Text(if(enrolling)ui("Read now…") else ui("Record this sentence"))}
        MonoMuted(ui("${profile.samples} of 3 samples saved","已保存 ${profile.samples} / 3 段样本"))
        TextButton(onClick={NotetakerPreferences.completeOnboarding(context)},enabled=!enrolling){Text(ui("Skip for now"),color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
}

@Composable internal fun SettingsScreen(modifier:Modifier=Modifier,onExit:()->Unit){
    var page by remember { mutableStateOf(SettingsPage.HOME) }
    var recordingId by remember { mutableStateOf<String?>(null) }
    fun back() {
        when {
            recordingId != null -> recordingId = null
            page != SettingsPage.HOME -> page = SettingsPage.HOME
            else -> onExit()
        }
    }
    BackHandler { back() }
    val pageScroll=rememberScrollState()
    val entrance=remember{Animatable(0f)}
    val pageEntrance=remember{Animatable(0f)}
    LaunchedEffect(Unit){entrance.animateTo(1f,tween(720,easing=FastOutSlowInEasing))}
    LaunchedEffect(page, recordingId){
        pageScroll.scrollTo(0)
        pageEntrance.snapTo(0f)
        pageEntrance.animateTo(1f,tween(340,easing=FastOutSlowInEasing))
    }
    Box(modifier.fillMaxWidth().fillMaxHeight().background(MaterialTheme.colorScheme.background)){
        if(MaterialTheme.colorScheme.outline != MaterialTheme.colorScheme.onBackground) SettingsBlueprintField(entrance.value)
        Text("NT // FS 04",color=MaterialTheme.colorScheme.onBackground.copy(alpha=.25f*entrance.value),fontFamily=FontFamily.Monospace,fontSize=8.sp,modifier=Modifier.align(Alignment.TopEnd).padding(top=18.dp,end=32.dp))
        Column(Modifier.fillMaxSize().padding(start=34.dp,end=34.dp,top=26.dp,bottom=22.dp).graphicsLayer{alpha=entrance.value;translationX=22f*(1f-entrance.value)}){
            Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically){
                Text(if(page==SettingsPage.HOME)"×" else "‹",color=MaterialTheme.colorScheme.onBackground,fontSize=if(page==SettingsPage.HOME)25.sp else 33.sp,modifier=Modifier.width(44.dp).clickable{back()})
                Text(page.title().uppercase(),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.titleMedium.copy(fontWeight=FontWeight.SemiBold),maxLines=1)
            }
            Text(ui("ROOT / NOTETAKER / ")+page.route(),color=MaterialTheme.colorScheme.onBackground.copy(alpha=.67f),fontFamily=FontFamily.Monospace,fontSize=8.sp,letterSpacing=.55.sp)
            Spacer(Modifier.height(9.dp))
            Column(Modifier.fillMaxWidth().weight(1f).then(if(page==SettingsPage.RECORDINGS) Modifier else Modifier.verticalScroll(pageScroll)).graphicsLayer{alpha=pageEntrance.value;translationX=24f*(1f-pageEntrance.value);rotationZ=1.7f*(1f-pageEntrance.value)},verticalArrangement=Arrangement.spacedBy(8.dp)){
                when(page){
                    SettingsPage.HOME->SettingsHome{page=it}
                    SettingsPage.QUEUE->QueuePage()
                    SettingsPage.OWNER->OwnerPage()
                    SettingsPage.PEOPLE->PeoplePage()
                    SettingsPage.SYSTEM->SystemPage(openReset={page=SettingsPage.RESET},openErrors={page=SettingsPage.ERRORS})
                    SettingsPage.NOLEE_AI->NoleeAiPage(openVoice={page=SettingsPage.NOLEE_AI_VOICE})
                    SettingsPage.NOLEE_AI_VOICE->NoleeAiVoicePage(onChosen={page=SettingsPage.NOLEE_AI})
                    SettingsPage.LANGUAGE->LanguagePage()
                    SettingsPage.COLORS->ColorsPage()
                    SettingsPage.RECORDINGS->RecordingLibrary(recordingId){recordingId=it}
                    SettingsPage.RESET->ResetPage(pageScroll)
                    SettingsPage.ERRORS->ErrorLogsPage()
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable private fun SettingsPage.title()=when(this){SettingsPage.HOME->ui("Settings");SettingsPage.QUEUE->ui("Processing queue");SettingsPage.OWNER->ui("Owner voice");SettingsPage.PEOPLE->ui("People registry");SettingsPage.SYSTEM->ui("System");SettingsPage.LANGUAGE->ui("Language");SettingsPage.COLORS->ui("Colors");SettingsPage.RECORDINGS->ui("Recordings");SettingsPage.RESET->ui("Developer reset");SettingsPage.ERRORS->ui("Error logs");SettingsPage.NOLEE_AI->"Nolee AI";SettingsPage.NOLEE_AI_VOICE->ui("Spoken voice")}
@Composable private fun SettingsPage.route()=when(this){SettingsPage.HOME->ui("INDEX");SettingsPage.QUEUE->ui("QUEUE");SettingsPage.OWNER->ui("OWNER / VOICE");SettingsPage.PEOPLE->ui("PEOPLE");SettingsPage.SYSTEM->ui("SYSTEM");SettingsPage.LANGUAGE->ui("LANGUAGE");SettingsPage.COLORS->ui("COLORS");SettingsPage.RECORDINGS->ui("RECORDINGS");SettingsPage.RESET->ui("SYSTEM / RESET");SettingsPage.ERRORS->ui("SYSTEM / ERRORS");SettingsPage.NOLEE_AI->"NOLEE AI";SettingsPage.NOLEE_AI_VOICE->ui("NOLEE AI / VOICE")}

@Composable private fun SettingsBlueprintField(progress:Float){
    val line=MaterialTheme.colorScheme.onBackground
    Canvas(Modifier.fillMaxSize()){
        val grid=line.copy(alpha=.055f*progress);val major=line.copy(alpha=.10f*progress)
        var x=0f;var column=0
        while(x<=size.width){drawLine(if(column%4==0)major else grid,Offset(x,0f),Offset(x,size.height),if(column%4==0).75f else .45f);x+=24f;column++}
        var y=0f;var row=0
        while(y<=size.height){drawLine(if(row%4==0)major else grid,Offset(0f,y),Offset(size.width,y),if(row%4==0).75f else .45f);y+=24f;row++}
        val node=Offset(size.width*.79f,size.height*.27f)
        drawCircle(major,46f,node,style=Stroke(.75f));drawCircle(grid,69f,node,style=Stroke(.5f));drawLine(major,node.copy(x=node.x-82f),node.copy(x=node.x+82f),.65f);drawLine(major,node.copy(y=node.y-82f),node.copy(y=node.y+82f),.65f)
        val trace=Path().apply{moveTo(0f,size.height*.76f);lineTo(size.width*.21f,size.height*.69f);lineTo(size.width*.43f,size.height*.73f);lineTo(size.width*.67f,size.height*.61f);lineTo(size.width,size.height*.65f)}
        drawPath(trace,major,style=Stroke(.75f,cap=StrokeCap.Square))
    }
}

@Composable private fun SettingsHome(open:(SettingsPage)->Unit){
    val context=LocalContext.current;val autoRecord by RuntimeState.autoRecordEnabled.collectAsState();val rotation by RuntimeState.rotation.collectAsState();val queue by RuntimeState.backgroundQueue.collectAsState();val people by RuntimeState.voicePeople.collectAsState();val capacity by RuntimeState.voiceprintCapacityUsed.collectAsState()
    NavButton("Recordings","Listen and read"){open(SettingsPage.RECORDINGS)}
    ScreenRotationPicker(rotation){NotetakerPreferences.setScreenRotation(context,it)}
    val theme by RuntimeState.theme.collectAsState()
    NavButton("Colors",ui(theme.title)){open(SettingsPage.COLORS)}
    NavButton("Language",ui("English / 简体中文","简体中文 / English")){open(SettingsPage.LANGUAGE)}
    SettingsSection("CAPTURE BEHAVIOUR")
    SettingToggleCard("Auto record","VOICE START · SILENCE STOP",autoRecord){enabled->NotetakerPreferences.setAutoRecord(context,enabled);ai.nolee.notetaker.recording.AutoRecordingService.setEnabled(context,enabled)}
    SettingsSection("NOLEE AI")
    val talk by RuntimeState.talkEnabled.collectAsState()
    SettingToggleCard("Hold to talk","USE NOLEE AI",talk){NotetakerPreferences.setTalk(context,it)}
    if(talk) NavButton("Nolee AI","Voice, web search and allowance"){open(SettingsPage.NOLEE_AI)}
    SettingsSection("FILESYSTEM")
    NavButton("Processing queue",if(queue.isEmpty())"No recent jobs" else ui("${queue.size} recent jobs","最近 ${queue.size} 个任务"),true){open(SettingsPage.QUEUE)}
    if(ProviderConfig.voice) NavButton("Owner voice","Manage your voiceprint"){open(SettingsPage.OWNER)}
    if(ProviderConfig.voice) NavButton("People registry",capacity?.let{ui("${people.size} people · $it / 1000 seats","${people.size} 人 · 已用 $it / 1000")}?:ui("${people.size} people","${people.size} 人"),true){open(SettingsPage.PEOPLE)}
    NavButton("System","Services, logs and reset"){open(SettingsPage.SYSTEM)}
    LauncherExit()
}

@Composable private fun LauncherExit(){
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    NavButton("Exit kiosk","Return to Nolee Launcher") {
        if(!busy) scope.launch {
            busy=true
            notice=""
            try {
                val state=NoleeLauncher.status(context)
                if(state?.kiosked==true || state?.status=="recovery" || state?.status=="interrupted"){
                    val result=NoleeLauncher.exitKiosk(context)
                    if(!result.ok) notice=result.reason ?: "Launcher declined exit"
                } else {
                    val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage("io.kungcorp.nolee.launcher")
                    if(intent.resolveActivity(context.packageManager)==null) notice="Nolee Launcher unavailable"
                    else context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } catch(e:Exception) { notice="Unable to open Nolee Launcher" }
            finally { busy=false }
        }
    }
    if(notice.isNotEmpty()) Muted(ui(notice,"无法退出，请检查启动器设置"))

}

@Composable private fun ScreenRotationPicker(selected:ScreenRotation,onChange:(ScreenRotation)->Unit){
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface,RoundedCornerShape(4.dp)).border(1.dp,MaterialTheme.colorScheme.onBackground.copy(alpha=.25f),RoundedCornerShape(4.dp)).padding(horizontal=11.dp,vertical=9.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(ui("SCREEN ROTATION"),color=MaterialTheme.colorScheme.onBackground,fontFamily=FontFamily.Monospace,fontSize=9.sp,fontWeight=FontWeight.Medium,letterSpacing=.45.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            ScreenRotation.entries.forEach { option ->
                ScreenRotationChoice(option.degrees.toString()+"°",selected==option,Modifier.weight(1f)){onChange(option)}
            }
        }
    }
}

@Composable private fun ScreenRotationChoice(label:String,selected:Boolean,modifier:Modifier=Modifier,onClick:()->Unit){
    Box(modifier.height(34.dp).background(if(selected)MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(3.dp)).border(1.dp,if(selected)MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onBackground.copy(alpha=.2f),RoundedCornerShape(3.dp)).clickable(onClick=onClick),contentAlignment=Alignment.Center){
        Text(label,color=if(selected)MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onBackground.copy(alpha=.7f),fontFamily=FontFamily.Monospace,fontWeight=FontWeight.SemiBold,fontSize=8.sp,letterSpacing=.65.sp)
    }
}

@Composable internal fun NavButton(title:String,subtitle:String,monoSubtitle:Boolean=false,recording:Boolean=false,click:()->Unit){
    val code=when(title){"Nolee AI"->"00";"Processing queue"->"01";"Owner voice"->"02";"People registry"->"03";"System"->"04";"Error logs"->"E1";"Developer reset"->"R0";else->"//"}
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface,RoundedCornerShape(4.dp)).border(1.dp,MaterialTheme.colorScheme.onBackground.copy(alpha=.25f),RoundedCornerShape(4.dp)).clickable(onClick=click).padding(horizontal=10.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.size(29.dp).border(1.dp,MaterialTheme.colorScheme.onBackground.copy(alpha=.34f),RoundedCornerShape(2.dp)),contentAlignment=Alignment.Center){Text(code,color=MaterialTheme.colorScheme.onBackground.copy(alpha=.8f),fontFamily=FontFamily.Monospace,fontSize=8.sp)}
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f),horizontalAlignment=Alignment.Start){Text(if(recording) title else ui(title).uppercase(),color=MaterialTheme.colorScheme.onBackground,fontFamily=FontFamily.Monospace,fontWeight=FontWeight.SemiBold,fontSize=10.sp,letterSpacing=.55.sp,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis);Text(if(recording) subtitle else ui(subtitle).uppercase(),color=MaterialTheme.colorScheme.onBackground.copy(alpha=.72f),style=MaterialTheme.typography.bodySmall.copy(fontFamily=if(monoSubtitle)NoleeMonoFamily else FontFamily.Monospace,fontSize=7.sp,letterSpacing=.25.sp),maxLines=2)}
        Text(ui("OPEN  ›"),color=MaterialTheme.colorScheme.onBackground.copy(alpha=.68f),fontFamily=FontFamily.Monospace,fontSize=7.sp)
    }
}

@Composable private fun SettingsSection(label:String)=Text(ui(label),color=MaterialTheme.colorScheme.onBackground.copy(alpha=.66f),fontFamily=FontFamily.Monospace,fontSize=7.sp,letterSpacing=.7.sp,modifier=Modifier.padding(top=5.dp,bottom=1.dp))

@Composable private fun SettingToggleCard(title:String,detail:String,on:Boolean,onChange:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface,RoundedCornerShape(4.dp)).border(1.dp,MaterialTheme.colorScheme.onBackground.copy(alpha=.2f),RoundedCornerShape(4.dp)).clickable{onChange(!on)}.padding(horizontal=11.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text(ui(title).uppercase(),color=MaterialTheme.colorScheme.onBackground,fontFamily=FontFamily.Monospace,fontSize=9.sp,fontWeight=FontWeight.Medium,letterSpacing=.45.sp);Text(ui(detail),color=MaterialTheme.colorScheme.onBackground.copy(alpha=.72f),fontFamily=FontFamily.Monospace,fontSize=7.sp,letterSpacing=.25.sp)}
        MonoToggle(on){onChange(!on)}
    }
}

@Composable private fun MonoToggle(on:Boolean,onClick:()->Unit){
    Box(Modifier.size(width=43.dp,height=23.dp).background(if(on)MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(12.dp)).clickable(onClick=onClick)){
        Box(Modifier.padding(3.dp).size(17.dp).align(if(on)Alignment.CenterEnd else Alignment.CenterStart).background(if(on)MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.outline,RoundedCornerShape(9.dp)))
    }
}

@Composable private fun NoleeAiPage(openVoice:()->Unit){
    val context=LocalContext.current
    val silent by RuntimeState.silentMode.collectAsState()
    val web by RuntimeState.webSearch.collectAsState()
    val voice by RuntimeState.voice.collectAsState()
    var account by remember{mutableStateOf<NoleeTalkClient.Account?>(null)}
    var loading by remember{mutableStateOf(true)}
    LaunchedEffect(Unit){
        loading=true
        account=runCatching{NoleeTalkClient().account()}.getOrElse{
            NoleeTalkClient.Account("error",it.message?:"Nolee AI could not be checked.")
        }
        loading=false
    }
    SettingsSection("VOICE")
    SettingToggleCard("Spoken answers","TURN OFF FOR TEXT ONLY",!silent){NotetakerPreferences.setSpokenAnswers(context,it)}
    NavButton("Spoken voice",voice){openVoice()}
    SettingsSection("WEB")
    SettingToggleCard("Web search","CURRENT FACTS WHEN NEEDED",web){NotetakerPreferences.setWebSearch(context,it)}
    Muted(ui("On, Nolee AI may search the web for current facts. This uses the shared search allowance."))
    SettingsSection("ALLOWANCE")
    if(loading) MonoMuted(ui("Checking Nolee AI…"))
    else {
        val info=account
        CardBlock{
            StatusLine("Status",when(info?.status){"active"->"active";"pending"->"not active";"expired"->"expired";else->"attention"},info?.status=="active")
            if(info?.requestsLimit!=null) StatusLine("This month","${info.requestsRemaining?:0}/${info.requestsLimit}",true)
            if(info?.dailyLimit!=null) StatusLine("Today","${info.dailyRemaining?:0}/${info.dailyLimit}",true)
            if(info?.searchesLimit!=null) StatusLine("Web search","${info.searchesRemaining?:0}/${info.searchesLimit}",true)
            info?.validUntil?.take(10)?.let{ StatusLine("Included until",it,true) }
        }
        val message = info?.message ?: "Activate and manage the key in Nolee Launcher → Applications → Nolee AI."
        val localized = ui(message)
        Muted(if(info?.status=="error" && localized==message) ui(message,"无法查询 Nolee AI，请检查网络和激活状态。") else localized)
        if(info?.dailyLimit!=null) Muted(ui("Question counts. Daily and monthly limits both apply. Today resets at midnight UTC."))
    }
}

@Composable private fun NoleeAiVoicePage(onChosen:()->Unit){
    val context=LocalContext.current
    val current by RuntimeState.voice.collectAsState()
    SettingsSection("SPOKEN VOICE")
    NoleeTalkClient.VOICES.forEach{name->
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface,RoundedCornerShape(4.dp)).border(1.dp,MaterialTheme.colorScheme.onBackground.copy(alpha=if(name==current).55f else .2f),RoundedCornerShape(4.dp)).clickable{NotetakerPreferences.setVoice(context,name);onChosen()}.padding(horizontal=11.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
            Text(ui(name).uppercase(),color=MaterialTheme.colorScheme.onBackground,fontFamily=FontFamily.Monospace,fontSize=10.sp,fontWeight=FontWeight.SemiBold,letterSpacing=.45.sp,modifier=Modifier.weight(1f))
            if(name==current) Text(ui("ON"),color=MaterialTheme.colorScheme.onBackground.copy(alpha=.82f),fontFamily=FontFamily.Monospace,fontSize=8.sp)
        }
    }
    Muted(ui("Nolee AI uses this voice when spoken answers are on."))
}

@Composable private fun QueuePage(){val queue by RuntimeState.backgroundQueue.collectAsState()
    if(queue.isEmpty()) Muted(ui("No recordings have been queued yet."))
    queue.take(30).forEach{item->CardBlock{Text(sessionRange(item.recordingStartMs,item.recordingEndMs),color=MaterialTheme.colorScheme.onBackground,fontSize=9.sp,fontFamily=NoleeMonoFamily);Text(ui(item.state),color=when(item.state){ProcessingQueueStore.COMPLETED->MaterialTheme.colorScheme.onBackground;ProcessingQueueStore.FAILED->MaterialTheme.colorScheme.error;else->MaterialTheme.colorScheme.onSurfaceVariant},style=MaterialTheme.typography.labelSmall);Text(LocalLanguage.current.queue(item.message),maxLines=3,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)}}
}

@Composable private fun OwnerPage(){val context=LocalContext.current;val profile by RuntimeState.ownerProfile.collectAsState();val scope=rememberCoroutineScope();var name by remember(profile.name){mutableStateOf(profile.name)};var enrolling by remember{mutableStateOf(false)}
    Muted(ui("Teach Nolee your voice so it can separate you from other speakers."))
    OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(ui("Owner name"))},colors=fieldColors())
    CardBlock{MonoMuted(if(profile.samples>=3)ui("OPTIONAL REFRESH") else ui("SAMPLE ${profile.samples+1} OF 3","第 ${profile.samples+1} 段，共 3 段"));Text(ui(OwnerVoiceEnrollment.sentences[profile.samples.coerceIn(0,2)]),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.bodyMedium)}
    Button(onClick={scope.launch{enrolling=true;runCatching{OwnerVoiceEnrollment.captureAndEnroll(context.applicationContext,name)}.onFailure{RuntimeState.status.value="Owner enrollment failed: ${it.message}"};enrolling=false}},enabled=name.isNotBlank()&&!enrolling,modifier=Modifier.fillMaxWidth()){Text(if(enrolling)ui("Read now…") else if(profile.samples>=3)ui("Refresh voiceprint") else ui("Record this sentence"))}
    Muted(ui("${profile.samples} samples enrolled · 3 recommended","已录入 ${profile.samples} 段，建议录满 3 段"))
}

@Composable private fun PeoplePage(){
    val context=LocalContext.current;val people by RuntimeState.voicePeople.collectAsState();val reviews by RuntimeState.voiceReviews.collectAsState();val capacity by RuntimeState.voiceprintCapacityUsed.collectAsState();val owner by RuntimeState.ownerProfile.collectAsState();val scope=rememberCoroutineScope();var search by remember{mutableStateOf("")};var renameId by remember{mutableStateOf<String?>(null)};var rename by remember{mutableStateOf("")};var mergeId by remember{mutableStateOf<String?>(null)};var reviewName by remember(reviews.firstOrNull()?.id){mutableStateOf("")}
    val linkedSeats=people.count{it.voicePrintId.isNotBlank()}+if(owner.voicePrintId.isNotBlank())1 else 0
    MonoMuted(ui("${people.size} managed people","已管理 ${people.size} 位说话人"))
    MonoMuted(capacity?.let{ui("$it / ${TencentVoiceprintClient.MANAGED_CAPACITY} Tencent seats used · ${(it-linkedSeats).coerceAtLeast(0)} legacy/unlinked","已用 $it / ${TencentVoiceprintClient.MANAGED_CAPACITY} 个声纹名额，${(it-linkedSeats).coerceAtLeast(0)} 个未关联")}?:ui("Tencent capacity unavailable"))
    if(reviews.isNotEmpty())MonoMuted(ui("${reviews.size} historical voice clips awaiting review","有 ${reviews.size} 段录音待确认"))
    Muted(ui("Play 1–3 are separate clips Nolee currently believes are the same speaker. ‘This is me’ assigns that voice to the owner; Merge combines two non-owner entries."))
    if(people.isNotEmpty())OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(ui("Find a person"))},colors=fieldColors())
    val shown=people.filter{search.isBlank()||it.label.contains(search,true)||it.contexts.any{tag->tag.contains(search,true)}}.take(50)
    if(people.isEmpty())Muted(ui("Recurring unknown speakers will appear here."))
    shown.forEach{person->CardBlock{
        Text(person.label,color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.labelMedium);MonoMuted(ui("${person.status} · ${person.encounterSessionIds.size} encounters","${ui(person.status)} · 出现 ${person.encounterSessionIds.size} 次"));MonoMuted(ui("Last seen ${settingTime(person.lastSeenMs)}","最近出现于 ${settingTime(person.lastSeenMs)}"))
        if(person.contexts.isNotEmpty())Text(person.contexts.joinToString(" · "),maxLines=2,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){person.samples.take(3).forEachIndexed{i,s->Column(horizontalAlignment=Alignment.CenterHorizontally){OutlinedButton({runCatching{VoiceSamplePlayer.play(context,s.path)}},contentPadding=PaddingValues(horizontal=8.dp)){Text(ui("Play ${i+1}","播放 ${i+1}"),color=MaterialTheme.colorScheme.onBackground)};TextButton({scope.launch{VoicePersonStore.removeSample(context,person.id,s.path)}},contentPadding=PaddingValues(horizontal=3.dp,vertical=0.dp)){Text(ui("Wrong"),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelSmall)}}}}
        if(renameId==person.id){OutlinedTextField(rename,{rename=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(ui("Name"))},colors=fieldColors());Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){Button({scope.launch{VoicePersonStore.confirm(context,person.id,rename);renameId=null}},enabled=rename.isNotBlank()){Text(ui("Save"))};OutlinedButton({renameId=null}){Text(ui("Cancel"),color=MaterialTheme.colorScheme.onBackground)}}}
        else {Row(horizontalArrangement=Arrangement.spacedBy(3.dp)){SmallAction(ui("Rename")){renameId=person.id;rename=person.label};SmallAction(if(mergeId==person.id)ui("Cancel") else ui("Merge")){mergeId=if(mergeId==person.id)null else person.id};SmallAction(ui("Forget")){scope.launch{runCatching{VoicePersonStore.forget(context,person.id)}}}};OutlinedButton({scope.launch{runCatching{VoicePersonStore.mergeIntoOwner(context,person.id)}.onFailure{RuntimeState.status.value="Owner merge failed: ${it.message}"}}},Modifier.fillMaxWidth(),enabled=owner.voicePrintId.isNotBlank()){Text(ui("This is me · merge into owner"),color=MaterialTheme.colorScheme.onBackground)}}
        mergeId?.takeIf{it!=person.id}?.let{source->Button({scope.launch{runCatching{VoicePersonStore.merge(context,source,person.id)};mergeId=null}},Modifier.fillMaxWidth()){Text(ui("Merge into ${person.label}","合并到${person.label}"),maxLines=2)}}
    }}
    reviews.firstOrNull()?.let{review->CardBlock{Text(ui("Unassigned voice clip"),color=MaterialTheme.colorScheme.onBackground);Muted(ui("This clip was not confidently matched. Assign it to you or create a named person."));Text(review.sample,maxLines=2,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall);OutlinedButton({runCatching{VoiceSamplePlayer.play(context,review.clipPath)}},Modifier.fillMaxWidth()){Text(ui("Play sample"),color=MaterialTheme.colorScheme.onBackground)};OutlinedButton({scope.launch{runCatching{VoiceReviewStore.assignToOwner(context,review)}.onFailure{RuntimeState.status.value="Owner assignment failed: ${it.message}"}}},Modifier.fillMaxWidth(),enabled=owner.voicePrintId.isNotBlank()){Text(ui("This is me · assign to owner"),color=MaterialTheme.colorScheme.onBackground)};OutlinedTextField(reviewName,{reviewName=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(ui("Create person named"))},colors=fieldColors());Button({scope.launch{runCatching{VoiceReviewStore.enroll(context,review,reviewName)}}},Modifier.fillMaxWidth(),enabled=reviewName.isNotBlank()){Text(ui("Create named person"))}}}
}

@Composable private fun SystemPage(openReset:()->Unit,openErrors:()->Unit){
    SettingsSection("SERVICES")
    CardBlock{
        ConfigLine("Speech Recognition",ProviderConfig.stt)
        ConfigLine("Summaries",ProviderConfig.llm)
        ConfigLine("Note sync",ProviderConfig.sync)
        ConfigLine("Voice ID",ProviderConfig.voice)
    }
    if(ProviderConfig.sync) Text(ProviderConfig.GITHUB_OWNER + "/" + ProviderConfig.GITHUB_REPO,color=MaterialTheme.colorScheme.onSurfaceVariant,fontFamily=NoleeMonoFamily,fontSize=8.sp,lineHeight=11.sp)
    NavButton("Error logs","Recent technical failures",click=openErrors)
    NavButton("Developer reset","Local data and preferences",click=openReset)
}

@Composable private fun ErrorLogsPage(){var errors by remember{mutableStateOf<List<DiagnosticError>>(emptyList())};var loaded by remember{mutableStateOf(false)}
    LaunchedEffect(Unit){errors=withContext(Dispatchers.IO){AppDiagnostics.recentErrors()};loaded=true}
    if(loaded&&errors.isEmpty())Muted(ui("No errors have been recorded."))
    errors.forEach{error->CardBlock{Text(error.component,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelMedium);Text(error.timestamp.replace('T',' ').take(19),color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelSmall);Text(error.message,color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.bodySmall,maxLines=6)}}
}

private enum class ResetChoice(val title:String,val detail:String){
    QUEUE("Queue log","Clears the visible processing history only. Recordings and completed memories remain."),
    VOICE("Voice identity","Clear local voice identity and people. Remote voiceprints are retained."),
    ALL("Full development reset","Clear local recordings, notes and preferences. Provider configuration and remote copies are retained.")
}

@Composable private fun LanguagePage(){
    val context = LocalContext.current
    val language = LocalLanguage.current
    SettingsSection("LANGUAGE")
    UiLanguage.entries.forEach { option ->
        val selected = option == language
        val colors = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(4.dp)
        Row(Modifier.fillMaxWidth()
            .background(if(selected) colors.onBackground else colors.surface,shape)
            .border(1.dp,colors.outline,shape)
            .clickable { NotetakerPreferences.setLanguage(context,option) }
            .padding(horizontal=12.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
            val ink = if(selected) colors.background else colors.onBackground
            Text(option.nativeName,Modifier.weight(1f),color=ink,fontFamily=FontFamily.Monospace,
                fontWeight=FontWeight.SemiBold,fontSize=11.sp)
            Text(if(selected) "✓" else option.tag.uppercase(),color=ink,fontFamily=FontFamily.Monospace,fontSize=9.sp)
        }
    }
}

@Composable private fun ColorsPage(){
    val context=LocalContext.current
    val current by RuntimeState.theme.collectAsState()
    SettingsSection("APP COLORS")
    FaceTheme.entries.forEach { preset ->
        val chosen = current == preset
        val shape = RoundedCornerShape(4.dp)
        Row(Modifier.fillMaxWidth().background(preset.paper,shape)
            .border(if(chosen) 2.dp else 1.dp,if(chosen) preset.accent else MaterialTheme.colorScheme.surfaceVariant,shape)
            .clickable{ NotetakerPreferences.setTheme(context,preset) }
            .padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            Text((if(chosen) "✓ " else "")+ui(preset.title).uppercase(),Modifier.weight(1f),
                color=preset.ink,fontFamily=FontFamily.Monospace,fontWeight=FontWeight.Bold,fontSize=10.sp)
            listOf(preset.ink,preset.detail,if(preset.press) preset.alternate else preset.accent).forEach {
                Spacer(Modifier.size(12.dp).background(it))
            }
        }
    }
}

@Composable private fun ResetPage(pageScroll:androidx.compose.foundation.ScrollState){
    val context=LocalContext.current;val scope=rememberCoroutineScope();var confirm by remember{mutableStateOf<ResetChoice?>(null)};var busy by remember{mutableStateOf(false)};var result by remember{mutableStateOf("")}
    DisposableEffect(Unit){AutoRecordingService.pause(context);onDispose{if(!RuntimeState.resetInProgress.value&&RuntimeState.autoRecordEnabled.value)AutoRecordingService.resume(context)}}
    Text(ui("Clear the queue display, or return the app to a clean development baseline."),color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
    if(result.isNotBlank())CardBlock{Text(if(result.startsWith("Reset failed")) ui(result,"重置失败，请查看错误日志") else ui(result),color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.bodySmall)}
    ResetChoice.entries.forEach{choice->CardBlock{
        Text(ui(choice.title),color=if(choice==ResetChoice.ALL)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.labelMedium)
        Text(ui(choice.detail),color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
        if(confirm==choice){
            Text(ui("This cannot be undone from the app."),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelSmall)
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){Button(onClick={scope.launch{busy=true;result="";if(choice==ResetChoice.ALL)RuntimeState.resetInProgress.value=true;runCatching{when(choice){ResetChoice.QUEUE->{DeveloperResetManager.clearQueue(context);"Queue log cleared"};ResetChoice.VOICE->{DeveloperResetManager.clearVoiceIdentity(context);"Voice identity cleared; re-enrol in Owner settings"};ResetChoice.ALL->{AutoRecordingService.pause(context);context.startService(Intent(context,RecordingService::class.java).setAction(RecordingService.ACTION_STOP));kotlinx.coroutines.delay(350);DeveloperResetManager.fullReset(context);"Local reset complete"}}}.onSuccess{result=it}.onFailure{result="Reset failed: ${it.message}"};if(choice==ResetChoice.ALL)RuntimeState.resetInProgress.value=false;busy=false;confirm=null;pageScroll.scrollTo(0)}},enabled=!busy,colors=ButtonDefaults.buttonColors(containerColor=Color(0xFFB3261E),contentColor=Color.White)){Text(if(busy)ui("Resetting…") else ui("Confirm reset"))};OutlinedButton({confirm=null},enabled=!busy){Text(ui("Cancel"),color=MaterialTheme.colorScheme.onBackground)}}
        }else OutlinedButton(onClick={confirm=choice},enabled=!busy,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.outlinedButtonColors(contentColor=if(choice==ResetChoice.ALL)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground)){Text(ui(when(choice){ResetChoice.QUEUE->"Clear queue log";ResetChoice.VOICE->"Delete voice identity";ResetChoice.ALL->"Run full development reset"}))}
    }}
}

@Composable private fun SmallAction(label:String,click:()->Unit)=OutlinedButton(click,contentPadding=PaddingValues(horizontal=7.dp)){Text(label,color=MaterialTheme.colorScheme.onBackground,style=MaterialTheme.typography.labelSmall)}
@Composable private fun ConfigLine(name:String,ready:Boolean){Row(Modifier.fillMaxWidth()){Text(ui(name).uppercase(),color=MaterialTheme.colorScheme.onBackground,fontFamily=FontFamily.Monospace,fontSize=8.sp,modifier=Modifier.weight(1f));Text(if(ready)ui("READY") else ui("NOT SET"),color=MaterialTheme.colorScheme.onBackground.copy(alpha=if(ready).82f else .42f),fontFamily=FontFamily.Monospace,fontSize=8.sp)}}
@Composable private fun StatusLine(name:String,value:String,positive:Boolean){Row(Modifier.fillMaxWidth()){Text(ui(name).uppercase(),color=MaterialTheme.colorScheme.onBackground,fontFamily=FontFamily.Monospace,fontSize=8.sp,modifier=Modifier.weight(1f));Text(ui(value).uppercase(),color=MaterialTheme.colorScheme.onBackground.copy(alpha=if(positive).82f else .48f),fontFamily=FontFamily.Monospace,fontSize=8.sp)}}
@Composable private fun Muted(text:String)=Text(text,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
@Composable private fun MonoMuted(text:String)=Text(text,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall.copy(fontFamily=NoleeMonoFamily))
@Composable private fun CardBlock(content:@Composable ColumnScope.()->Unit)=Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface,RoundedCornerShape(4.dp)).border(1.dp,MaterialTheme.colorScheme.onBackground.copy(alpha=.2f),RoundedCornerShape(4.dp)).padding(horizontal=10.dp,vertical=9.dp),verticalArrangement=Arrangement.spacedBy(4.dp),content=content)
@Composable private fun fieldColors()=OutlinedTextFieldDefaults.colors(focusedTextColor=MaterialTheme.colorScheme.onBackground,unfocusedTextColor=MaterialTheme.colorScheme.onBackground,focusedLabelColor=MaterialTheme.colorScheme.onBackground,unfocusedLabelColor=MaterialTheme.colorScheme.onSurfaceVariant,cursorColor=MaterialTheme.colorScheme.onBackground,focusedBorderColor=MaterialTheme.colorScheme.onBackground.copy(alpha=.72f),unfocusedBorderColor=MaterialTheme.colorScheme.onBackground.copy(alpha=.22f),focusedContainerColor=MaterialTheme.colorScheme.surface,unfocusedContainerColor=MaterialTheme.colorScheme.surface)
