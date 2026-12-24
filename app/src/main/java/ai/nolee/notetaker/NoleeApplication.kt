package ai.nolee.notetaker

import android.app.Application
import ai.nolee.notetaker.validation.AppDiagnostics
import ai.nolee.notetaker.network.NetworkRecovery

class NoleeApplication:Application(){private lateinit var networkRecovery:NetworkRecovery;override fun onCreate(){super.onCreate();ai.nolee.notetaker.model.NotetakerPreferences.loadLanguage(this);ProviderConfig.load(this);AppDiagnostics.start(this);networkRecovery=NetworkRecovery(this);networkRecovery.start();ai.nolee.notetaker.pipeline.Retention.schedule(this)}}
