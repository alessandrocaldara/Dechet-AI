package com.example.dechet

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.dechet.databinding.ActivityMainBinding
import com.google.ai.client.generativeai.GenerativeModel
import com.google.ai.client.generativeai.type.content
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import java.util.Locale
import android.location.Geocoder
import android.widget.ImageView

import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException



@Serializable
data class RecyclageInfo(
    @SerialName("objet_principal")
    val objetPrincipal: String,

    @SerialName("materiau_principal")
    val materiauPrincipal: String,

    @SerialName("est_recyclable")
    val estRecyclable: String,

    @SerialName("poubelle_destination")
    val poubelleDestination: String,

    @SerialName("instructions_precises")
    val instructionsPrecises: String
)

// Stocke les infos d'un point pour pouvoir le filtrer plus tard
data class PointCollecte(
    val lat: Double,
    val lng: Double,
    val titre: String,
    val sousTitre: String,
    val dechetsAcceptes: Map<String, Int> // Ex: "VERRE" -> 1, "PAPIER" -> 0
)

class MainActivity : AppCompatActivity(), OnMapReadyCallback {
    private lateinit var binding: ActivityMainBinding
    private lateinit var mMap: GoogleMap

    private val listePointsCollecte = mutableListOf<PointCollecte>()
    private var lastUserLocation: android.location.Location? = null // Pour stocker la position

    //ask permission for location
    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted: Boolean ->
            if (isGranted) { //if yes start
                LaunchPhoto()
            } else {
                //else can't
                Toast.makeText(this, "Necessary to continue", Toast.LENGTH_LONG).show()
            }
        }

    //launch camera
    private val takePictureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val imageBitmap = result.data?.extras?.get("data") as? Bitmap
                if (imageBitmap != null) {
                    binding.imageView.visibility = View.VISIBLE
                    binding.chatbotResponse.visibility = View.GONE // Hide the welcome message

                    // Display the image
                    binding.imageView.setImageBitmap(imageBitmap)

                    // On lance l'analyse (votre code existant)
                    analyzeImageWithLocationAndGemini(imageBitmap)
                }
            } else {
                Toast.makeText(this, "Capture annulée", Toast.LENGTH_SHORT).show()
            }
        }

    //on creation of activity
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        //we use binding to access views
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        //when clicking
        binding.btnCapturePhoto.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                LaunchPhoto() //if permission already granted
            } else {
                demanderPermissionEtLancerCamera() //else ask
            }
        }
        //map initialization
        val mapFragment = supportFragmentManager
            .findFragmentById(R.id.map) as? SupportMapFragment
        mapFragment?.getMapAsync(this)
    }

    override fun onMapReady(googleMap: GoogleMap) {
        mMap = googleMap

        // 1. Centrer sur Genève par défaut
        val geneve = LatLng(46.2044, 6.1432)
        mMap.moveCamera(CameraUpdateFactory.newLatLngZoom(geneve, 12f))

        // 2. Afficher le point bleu "Ma Position" (si permission OK)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            mMap.isMyLocationEnabled = true
        }

        // 3. Charger les points de collecte depuis le web
        chargerPointsDeCollecte()
    }

    private fun demanderPermissionEtLancerCamera() {
        when {
            // Cas 1 : La permission est déjà accordée
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED -> {
                // On peut lancer l'appareil photo directement
                LaunchPhoto()
            }
            // Cas 2 : La permission n'est pas accordée, il faut la demander
            else -> {
                // Cela va afficher la fenêtre de dialogue système "Autoriser l'application..."
                requestPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
    }


    private fun chargerPointsDeCollecte() {
        val url = "https://vector.sitg.ge.ch/arcgis/rest/services/Hosted/GOL_DECHETTERIE/FeatureServer/0/query?where=1%3D1&outFields=*&outSR=4326&f=geojson"

        val client = OkHttpClient()
        val request = Request.Builder().url(url).build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { e.printStackTrace() }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!response.isSuccessful) return
                    val jsonString = response.body?.string() ?: return

                    try {
                        val features = JSONObject(jsonString).getJSONArray("features")
                        listePointsCollecte.clear()

                        for (i in 0 until features.length()) {
                            try {
                                val feature = features.getJSONObject(i)
                                val geometry = feature.getJSONObject("geometry")
                                val props = feature.getJSONObject("properties")

                                // 1. Géométrie (Code inchangé)
                                val typeGeometrie = geometry.getString("type")
                                var lat = 0.0
                                var lng = 0.0

                                if (typeGeometrie == "Point") {
                                    val coords = geometry.getJSONArray("coordinates")
                                    lng = coords.getDouble(0); lat = coords.getDouble(1)
                                } else {
                                    val rings = geometry.getJSONArray("coordinates")
                                    val firstRing = rings.getJSONArray(0)
                                    val firstPoint = if (firstRing.optJSONArray(0) != null) firstRing.getJSONArray(0) else firstRing
                                    lng = firstPoint.getDouble(0); lat = firstPoint.getDouble(1)
                                }

                                if (lat != 0.0) {
                                    // 2. SCANNER UNIVERSEL (C'est ici que ça change)

                                    val mapDechets = mutableMapOf<String, Int>()

                                    // On force les ESREC (gros centres) à tout accepter
                                    val typeCentre = props.optString("TYPE_CENTRE", "").lowercase() + " " + props.optString("NOM", "").lowercase()
                                    val estGrosCentre = typeCentre.contains("recuperation") || typeCentre.contains("esrec")

                                    // On initialise tout à 0 (ou 1 si c'est un gros centre)
                                    val baseVal = if (estGrosCentre) 1 else 0
                                    mapDechets["VERRE"] = baseVal
                                    mapDechets["PAPIER"] = baseVal
                                    mapDechets["PET"] = baseVal
                                    mapDechets["ALU"] = baseVal
                                    mapDechets["PILE"] = baseVal
                                    mapDechets["TEXTILE"] = baseVal
                                    mapDechets["ENCOMBRANT"] = baseVal
                                    mapDechets["FERRAILLE"] = baseVal
                                    mapDechets["ORGANIQUE"] = baseVal

                                    // On scanne TOUTES les colonnes du fichier pour trouver des indices
                                    val keys = props.keys()
                                    while(keys.hasNext()) {
                                        val key = keys.next() // Ex: "COL_VERRE_X"
                                        val keyUpper = key.uppercase()

                                        // On regarde la valeur (1, "1", "true", "Oui"...)
                                        val rawVal = props.opt(key).toString().uppercase()
                                        val estVrai = rawVal == "1" || rawVal == "TRUE" || rawVal == "OUI" || rawVal == "YES"

                                        if (estVrai) {
                                            if (keyUpper.contains("VERRE")) mapDechets["VERRE"] = 1
                                            if (keyUpper.contains("PAPIER") || keyUpper.contains("CARTON")) mapDechets["PAPIER"] = 1
                                            if (keyUpper.contains("PET") || keyUpper.contains("PLASTIQUE")) mapDechets["PET"] = 1
                                            if (keyUpper.contains("ALU") || keyUpper.contains("FER_BLANC")) mapDechets["ALU"] = 1
                                            if (keyUpper.contains("PILE") || keyUpper.contains("ACCU")) mapDechets["PILE"] = 1
                                            if (keyUpper.contains("TEXTILE") || keyUpper.contains("HABIT")) mapDechets["TEXTILE"] = 1
                                            if (keyUpper.contains("ENCOMBRANT")) mapDechets["ENCOMBRANT"] = 1
                                            if (keyUpper.contains("FERRAILLE") || keyUpper.contains("METAUX")) mapDechets["FERRAILLE"] = 1
                                            if (keyUpper.contains("ORGANIQUE") || keyUpper.contains("COMPOST")) mapDechets["ORGANIQUE"] = 1
                                        }
                                    }

                                    val point = PointCollecte(
                                        lat, lng,
                                        props.optString("ADRESSE", "Point de collecte"),
                                        props.optString("COMMUNE", ""),
                                        mapDechets
                                    )
                                    listePointsCollecte.add(point)
                                }
                            } catch (e: Exception) { }
                        }

                        // On affiche tout au début pour être sûr
                        //runOnUiThread { afficherTousLesPoints() }

                    } catch (e: Exception) { e.printStackTrace() }
                }
            }
        })
    }

    private fun afficherTousLesPoints() {
        if (!::mMap.isInitialized) return
        mMap.clear()
        listePointsCollecte.forEach { pt ->
            mMap.addMarker(MarkerOptions().position(LatLng(pt.lat, pt.lng)).title(pt.titre))
        }
    }


    private fun filtrerPointsPourMateriau(materiau: String) {
        // Sécurité
        if (listePointsCollecte.isEmpty()) return

        val mat = materiau.lowercase(Locale.getDefault())

        // 1. Identification du type de déchet (Même logique qu'avant)
        val champSITG = when {
            mat.contains("verre") || mat.contains("bouteille") -> "VERRE"
            mat.contains("papier") || mat.contains("carton") || mat.contains("journal") -> "PAPIER"
            mat.contains("pet") || mat.contains("plastique") -> "PET"
            mat.contains("alu") || mat.contains("canette") || mat.contains("métal") -> "ALU"
            mat.contains("pile") || mat.contains("batterie") -> "PILE"
            mat.contains("textile") || mat.contains("vêtement") || mat.contains("tissu") -> "TEXTILE"
            mat.contains("encombrant") || mat.contains("meuble") || mat.contains("bois") || mat.contains("céramique") -> "ENCOMBRANT"
            mat.contains("ferraille") -> "FERRAILLE"
            mat.contains("organique") || mat.contains("compost") || mat.contains("cuisine") -> "ORGANIQUE"
            else -> null
        }

        if (champSITG == null) {
            Toast.makeText(this, "Type '$materiau' non filtrable, j'affiche tout.", Toast.LENGTH_LONG).show()
            return
        }

        // 2. LE FILTRAGE SIMPLIFIÉ
        // On garde TOUS les points qui acceptent ce déchet (valeur == 1)
        val pointsFiltres = listePointsCollecte.filter {
            it.dechetsAcceptes[champSITG] == 1
        }

        // 3. MISE À JOUR DE LA CARTE
        if (pointsFiltres.isNotEmpty()) {
            findViewById<View>(R.id.map).visibility = View.VISIBLE
            mMap.clear() // IMPORTANT : On efface tous les anciens points

            // On ajoute un marqueur pour CHAQUE point trouvé
            pointsFiltres.forEach { pt ->
                mMap.addMarker(MarkerOptions()
                    .position(LatLng(pt.lat, pt.lng))
                    .title(pt.titre)
                    .snippet("Point pour : $champSITG"))
            }


            // Au lieu de zoomer sur un point, on zoome sur VOTRE position
            // pour que vous voyiez les points autour de vous.
            if (lastUserLocation != null) {
                val maPos = LatLng(lastUserLocation!!.latitude, lastUserLocation!!.longitude)
                mMap.animateCamera(CameraUpdateFactory.newLatLngZoom(maPos, 13f))
            } else {
                // Si pas de GPS, on centre sur le premier point trouvé
                val premier = pointsFiltres[0]
                mMap.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(premier.lat, premier.lng), 12f))
            }

            Toast.makeText(this, "${pointsFiltres.size} points de collecte trouvés pour : $champSITG", Toast.LENGTH_LONG).show()

        } else {
            Toast.makeText(this, "Aucun point ne semble accepter ce déchet ($champSITG).", Toast.LENGTH_LONG).show()
        }
    }
    //function when clicked on take a picture
    private fun LaunchPhoto() {
        //creat intent for base camera app
        val takePictureIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        //if camera app exist
        if (takePictureIntent.resolveActivity(packageManager) != null) {
            takePictureLauncher.launch(takePictureIntent)
        } else { //else no camera app
            Toast.makeText(this, "No camera app found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun analyzeImageWithLocationAndGemini(bitmap: Bitmap) {
        binding.chatbotResponse.visibility = View.VISIBLE
        binding.chatbotResponse.text = "Obtention de la localisation et analyse..."

        val fusedLocationClient = com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            binding.chatbotResponse.text = "Erreur : Permission de localisation manquante."
            return
        }

        fusedLocationClient.lastLocation.addOnSuccessListener { location ->
            if (location != null) {
                // On sauvegarde la position pour que le filtre puisse l'utiliser plus tard
                lastUserLocation = location


                // on centre la carte sur vous tout de suite
                if (::mMap.isInitialized) {
                    val userPos = LatLng(location.latitude, location.longitude)
                    mMap.animateCamera(CameraUpdateFactory.newLatLngZoom(userPos, 14f))
                }

                // 3. La suite ne change pas (Recherche de la ville + Gemini)
                val geocoder = Geocoder(this, Locale.getDefault())
                try {
                    val addresses = geocoder.getFromLocation(location.latitude, location.longitude, 1)
                    val ville = addresses?.firstOrNull()?.locality ?: "Inconnue"
                    analyzeImageWithGemini(bitmap, ville)
                } catch (e: Exception) {
                    analyzeImageWithGemini(bitmap, "Inconnue")
                }

            } else {
                Toast.makeText(this, "Localisation non trouvée (GPS vide).", Toast.LENGTH_LONG).show()
                analyzeImageWithGemini(bitmap, "Inconnue")
            }
        }.addOnFailureListener {
            Toast.makeText(this, "Erreur lors de l'obtention de la localisation.", Toast.LENGTH_LONG).show()
            analyzeImageWithGemini(bitmap, "Inconnue")
        }
    }
    private fun analyzeImageWithGemini(bitmap: Bitmap, ville: String) {
        // 1. Affichez un message de chargement pour l'utilisateur
        binding.chatbotResponse.visibility = View.VISIBLE
        binding.chatbotResponse.text = "Analyse de l'image en cours..."
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val generativeModel = GenerativeModel(
                    modelName = "gemini-2.0-flash",
                    apiKey = BuildConfig.GEMINI_API_KEY,
                )

                // 3. Le prompt : C'est ici que vous donnez vos instructions au modèle
                val prompt = """
                Tu es un assistant expert du recyclage. L'utilisateur se trouve dans la ville de : $ville, France.
                    Analyse l'image fournie et, en tenant compte des règles de tri spécifiques à la ville de $ville si tu les connais, réponds en suivant strictement ce format JSON:
                    {
                      "objet_principal": "Nom de l'objet",
                      "materiau_principal": "Matériau principal de l'objet",
                      "est_recyclable": "Oui / Non / Partiellement",
                      "poubelle_destination": "Jaune / Verte / Déchetterie / Ordures ménagères",
                      "instructions_precises": "Une courte phrase donnant un conseil. Par exemple: 'Videz bien le contenu avant de jeter' ou 'À $ville, les pots de yaourt vont dans le bac jaune'."
                    }
                    Si tu ne connais pas les règles spécifiques de $ville, applique les règles nationales françaises.
                    Ne fournis aucune information en dehors de ce format JSON.
                """.trimIndent()
                // 4. On combine l'image et le texte du prompt pour créer la requête
                val inputContent = content {
                    image(bitmap)
                    text(prompt)
                }
                // 5. On envoie la requête et on attend la réponse
                val response = generativeModel.generateContent(inputContent)

                // 6. On retourne sur le thread principal pour mettre à jour l'interface graphique
                withContext(Dispatchers.Main) {
                    val reponseBrute = response.text
                    if (reponseBrute != null) {
                        try{
                            val jsonPropre = reponseBrute.trimIndent()
                                .removePrefix("```json")
                                .removeSuffix("```")
                            val info: RecyclageInfo = Json.decodeFromString(jsonPropre)

                            // 3. On formate une belle chaîne de caractères pour l'affichage
                            val texteAffiche = """
                            Objet : ${info.objetPrincipal}
                            Matériau : ${info.materiauPrincipal}
                            
                            Recyclable : ${info.estRecyclable}
                            Destination : ${info.poubelleDestination}
                            
                            Conseil : ${info.instructionsPrecises}
                        """.trimIndent()

                            // 4. On affiche le texte formaté
                            binding.chatbotResponse.text = texteAffiche

                            filtrerPointsPourMateriau(info.materiauPrincipal)

                        } catch (e: Exception) {
                            // Si le parsing échoue (le modèle n'a pas renvoyé de JSON valide)
                            binding.chatbotResponse.text = "La réponse du modèle n'était pas au format attendu.\n\nRéponse brute :\n$reponseBrute"
                        }
                    } else {
                        binding.chatbotResponse.text = "Le modèle n'a pas pu générer de réponse pour cette image."
                    }
                }

            } catch (e: Exception) {
                // ... (la gestion d'erreur reste la même)
                withContext(Dispatchers.Main) {
                    binding.chatbotResponse.text = "Erreur lors de l'analyse : ${e.localizedMessage}"
                }
            }
        }
    }
}
