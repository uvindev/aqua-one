# Captain in Sinhala: the fixed lines (for Uvin to check)

**Status: written by Claude, not yet checked by a Sinhala speaker. Uvin: please read each line aloud and correct anything that sounds unnatural.** The source of truth is `app/src/main/java/com/iamuvin/copilot/Sinhala.kt`; change both together.

With System › Captain language set to Sinhala, only these lines switch to the Sinhala TTS voice. Everything else, and every caption on screen, stays English. The player needs a Sinhala voice in Speech Services by Google. Without one, the car says "Sinhala voice not installed on the player" and stays English. [UNVERIFIED: whether the player has an offline si-LK voice; `tasks/todo.md` asks for the `isLanguageAvailable(si-LK)` result.]

| When | English (the car's line, unchanged) | Sinhala |
|---|---|---|
| Fatigue 2 (eyes closed 1.5 s) | Wake up! Pull over when it's safe. | අවදි වෙන්න! ආරක්ෂිත තැනක වාහනය නවත්වන්න. |
| Fatigue 1 (3 long blinks in a minute) | You look tired. Time for a break. | ඔබට මහන්සි වගේ. විවේකයක් ගන්න වෙලාව හරි. |
| Distraction (looking away 3 s) | Eyes on the road. | ඇස් පාරට යොමු කරන්න. |
| Siren | Emergency vehicle nearby. Please make way. | හදිසි වාහනයක් ළඟින් එනවා. කරුණාකර ඉඩ දෙන්න. |
| Forward collision | Watch out! Vehicle ahead. | පරිස්සමින්! ඉදිරියෙන් වාහනයක්. |
| Speed sign (the number is filled in) | Speed limit 60. | වේග සීමාව පැයට කිලෝමීටර් 60යි. |
| Pothole | Pothole ahead. | ඉදිරියෙන් වළක් තියෙනවා. |
| Flooding | Flooding reported ahead. | ඉදිරියෙන් ගංවතුර වාර්තා වෙලා තියෙනවා. |
| Crash countdown | Possible crash. If you're all right, say cancel or tap Cancel. If not, the Pixel messages your Telegram in 60 seconds. | අනතුරක් වෙන්න ඇති. ඔබ හොඳින් නම්, කැන්සල් කියන්න, නැත්නම් කැන්සල් ඔබන්න. එහෙම නැත්නම්, තත්පර 60කින් පික්සල් එකෙන් ඔබේ ටෙලිග්‍රෑම් එකට පණිවිඩයක් යනවා. |
| Seat belt (start-up and boarding) | Please fasten your seat belt. | කරුණාකර ඔබේ ආසන පටිය පළඳින්න. |
| Captain Live: under 1 s behind the car ahead for 5 s (1.0.0 final) | Keep your distance. | ඉදිරි වාහනයට පරතරයක් තබන්න. |
| Captain Live: a bicycle within 15 m | Bike close by. | බයිසිකලයක් ළඟින් යනවා. |
| Captain Live: a person within 15 m | Person close by. | කෙනෙක් ළඟින් ඉන්නවා. |

Notes:
- Captain Live's chat line "The car ahead is moving." stays English: only safety lines switch voice. (Added 2026-12-23 by Claude, not yet checked.)
- "Cancel" is written කැන්සල් so the Sinhala voice says the English word: the offline recogniser still listens for "cancel", in either language.
- Pixel and Telegram are written in Sinhala letters (පික්සල්, ටෙලිග්‍රෑම්) because a Sinhala voice may skip Latin letters. [UNVERIFIED on the player's voice]
- In Sinhala the seat-belt line is said on its own, before the briefing, because a line that mixes the two languages can't switch voices half-way.
- **Leave-by (0.11) is not in the car's list:** the Pixel sends it as a Telegram message and a notification, with the event's title and times, so the car never speaks it. If the Link app ever speaks it, a suggested line for "Leave by 8:40 for <place>": `<place> යන්න 8:40ට පිටත් වෙන්න.`
