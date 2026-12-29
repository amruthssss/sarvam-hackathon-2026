# NativeGuide privacy notice

Last updated: 29 December 2026. Notice version 1.

NativeGuide is a voice guide for Android phones. It tells you, one step at a time, what to tap next in the app you are using, and you do every tap yourself. This notice explains what data NativeGuide uses, why, and what your rights are. It follows the EU General Data Protection Regulation (GDPR) and India's Digital Personal Data Protection Act, 2023 (DPDP Act).

The app shows a short summary of this notice and asks for your agreement before you can use it. You can read the full notice in the app at any time.

## Who is responsible

NativeGuide is a hackathon project. For questions about your data, or to use your rights, open an issue on the project's GitHub page: https://github.com/amruthssss/sarvam-hackathon-2026

## What NativeGuide uses, and when

NativeGuide uses data only while you are getting help, that is, after you tap the NativeGuide bubble and until the guide ends. The one exception is the optional list of your apps, described below: it is made only if you turn it on, and it stays on your phone.

| Data | Why | How long it is kept |
|---|---|---|
| Your voice, while you speak your request | To turn your words into text | Not kept. It is never saved to disk, on the phone or on the server. |
| Your typed request, if you type instead of speaking | To understand what you want to do | Not kept after the request ends. |
| The text and position of buttons and labels on the screen of the app you are getting help with | To work out the next step and show you where to tap | Not kept after the request ends. |
| Your chosen language | To speak and show the guide in your language | Kept on your phone only. |
| The names of the apps on your phone, only if you turn this on (known banking and payment apps are left out on your phone) | So the guide can tell you which app to open, for example a cab app when you want a ride | Kept on your phone until you tap **Forget my apps**. Sent with your requests while you get help, used for that request and then forgotten. Never stored on the server and never written to any log. |
| Your Sarvam API key | To use Sarvam's AI models on your behalf | Kept encrypted on your phone only. The server uses it for the request and then forgets it. |
| A random install number, made by the app | To apply a fair daily limit | The server keeps only a count, in memory. Counts reset every day. The number is not linked to you. |

## The list of your apps (optional)

NativeGuide can learn which apps are on your phone, so it can say "open Ola" instead of asking you to find a cab app. It does this only if you turn it on.

- It reads only the names of your apps, never what is inside them. Known banking and payment apps are left out on your phone, so their names are not sent.
- The list is kept on your phone. You can see it on the app's home screen.
- While you get help, the names are sent with each request to the NativeGuide server and to Sarvam AI, which use them only to work out the next step. The server never stores them and never writes them to any log.
- NativeGuide still points only at what is on your screen. The list only helps it choose which app to suggest.
- Tap **Forget my apps** at any time to delete the list from your phone. After that, no app names are sent.

## What NativeGuide never uses

- Passwords, one-time codes (OTPs), PINs, or text you type into fields.
- Banking, UPI and payment apps. NativeGuide does not guide them.
- The lock screen and the notification panel.
- Screenshots or screen recordings. NativeGuide takes none.

NativeGuide never taps, swipes or presses buttons for you. If you choose **Type it for me** on a typing step, it fills in only the words it showed you, and only after you say yes. It never presses Search, Send, Book or Pay.

The filters that keep sensitive text out are careful, but no filter is perfect. Please do not use NativeGuide on screens that show private information.

## Your Sarvam API key

- You enter your own key once in the app. The app stores it encrypted on your phone and shows only dots afterwards.
- With each request, the key is sent over a secure (HTTPS) connection to the NativeGuide server, which uses it only to call Sarvam for that request.
- The key is never saved on the server and never written to any log.
- You can remove the key from the app at any time.

## Who receives the data

- **The NativeGuide server**, hosted by Render in Singapore. It passes your request to Sarvam and sends the next step back to your phone. It stores nothing about you, including the names of your apps if you turned the app list on.
- **Sarvam AI**, in India. Its models turn speech into text, translate, work out the next step and turn the reply into speech. When you have turned the app list on, they also receive your app names to work out the next step. Sarvam processes your request under its own terms and privacy policy.

NativeGuide does not sell data, show ads, or use analytics or tracking.

## Legal basis

NativeGuide uses your data only with your consent (GDPR Article 6(1)(a); DPDP Act section 6). You give it by tapping **I agree** in the app. You can withdraw it at any time, and doing so does not affect help you already received.

## Your rights

You have the right to access, correct and erase your data, to object to its use, and to withdraw your consent. The server stores nothing about you, so there is nothing there to access or erase. To remove everything:

- tap **Forget my apps** on the app's home screen, which deletes the list of your apps;
- tap **Withdraw consent** in the app's privacy screen, which removes your key and your agreement;
- turn off the NativeGuide accessibility service in your phone's Settings; or
- uninstall the app.

You can also complain to your data protection authority. In India, that is the Data Protection Board of India.

## Automated decisions

NativeGuide uses AI to suggest the next step. It makes no decision about you that has legal or similarly significant effects, and you decide every action yourself.

## Children

NativeGuide is not meant for children under 16 without a parent's or guardian's help.

## Changes to this notice

If this notice changes, the app shows the new summary and asks for your agreement again.
