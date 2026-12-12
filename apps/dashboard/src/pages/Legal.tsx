import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import LanguageSwitch from '../components/LanguageSwitch';

const CONTACT = 'nextechitsolutions.dev@gmail.com';
const UPDATED = '2026-12-04';

type Section = { h: string; p: string[] };
type Doc = { title: string; intro: string; sections: Section[] };

const privacy: Record<'ar' | 'en', Doc> = {
  ar: {
    title: 'سياسة الخصوصية',
    intro: 'FamilyGuard تطبيق رقابة أبوية. ولي الأمر بيحط قواعد لموبايل طفله، والتطبيق بيطبّقها بشكل واضح للطفل. السياسة دي بتشرح إيه البيانات اللي بنجمعها، وليه، وإزاي بنحميها.',
    sections: [
      { h: 'بيانات ولي الأمر', p: ['الاسم، والبريد الإلكتروني، وكلمة السر (محفوظة مشفّرة بشكل لا يمكن استرجاعه)، أو هوية حساب Google لو دخلت بـ Google (الاسم، والبريد، ورقم تعريف الحساب فقط).', 'لغة العرض والإعدادات اللي بتختارها.'] },
      { h: 'بيانات الطفل وموبايله', p: ['اسم الطفل وسنة الميلاد (اختيارية) اللي ولي الأمر بيكتبها.', 'من موبايل الطفل: قائمة التطبيقات المثبتة وأيقوناتها، ووقت استخدام كل تطبيق يوميًا، وكمية استهلاك الإنترنت، ونسبة البطارية، وحالة صلاحيات FamilyGuard، وأسماء المواقع (الدومين فقط) اللي اتمنعت.', 'FamilyGuard لا يقرأ الرسائل ولا الصور ولا المكالمات ولا ما يكتبه الطفل، ولا يسجّل محتوى الصفحات، ولا يحدد الموقع الجغرافي.', 'فلترة المواقع بتحصل على الموبايل نفسه عن طريق DNS، ومفيش تصفح بيعدّي على سيرفراتنا.', 'لو فتحت قسم "الراوتر" في التطبيق: نوع الراوتر وموديله وإصدار السوفت وير، وعنوانه جوه شبكة البيت (زي 192.168.1.1)، وشكل صفحة الدخول بتاعته، وبعد ما تسجّل دخول للراوتر: أسماء صفحات الإعدادات وخاناتها بس (أسماء الخانات وأنواعها، من غير أي قيمة مكتوبة فيها)، عشان نعرف نضيف دعم أنهي راوترات. اسم المستخدم وكلمة سر الراوتر بيفضلوا متشفّرين على موبايلك ومش بيتبعتوا لينا أبدًا، ولا بنجمع الأجهزة المتصلة بالراوتر ولا اسم الواي فاي.', 'عشان كل موبايل ياخد فترة تجربة مجانية واحدة بس: كود متشفّر في اتجاه واحد (hash) معمول من رقم Android ID بتاع الموبايل. مينفعش يرجع للرقم الأصلي، ومش بيُستخدم في أي حاجة تانية.', 'قياس سرعة النت وزمن الاستجابة (في قسم الراوتر): بيانات قياس بس بتتبادل مع سيرفرات قياس عامة (Cloudflare و OVH و Hetzner و Google DNS) ومواقع Facebook و YouTube و Messenger وسيرفر Amazon في الشرق الأوسط (لتقدير ping لعبة PUBG)، ومفيش أي معلومة عنك بتتبعت.'] },
      { h: 'ليه بنستخدم البيانات دي', p: ['عشان نطبّق القواعد اللي ولي الأمر حطها، ونوريه التقارير والتنبيهات. مش بنبيع البيانات، ومش بنستخدمها في إعلانات، ومش بنشاركها مع أي طرف تالت غير مقدّمي الاستضافة اللي بيشغّلوا الخدمة.'] },
      { h: 'الحماية والتخزين', p: ['البيانات محفوظة على سيرفر خاص بينا، والاتصال كله مشفّر (HTTPS). كل أسرة بتشوف بياناتها هي بس.', 'بنحتفظ بالبيانات طول ما الحساب موجود. لو ولي الأمر مسح الطفل من لوحة التحكم، بياناته بتتمسح.'] },
      { h: 'حقوقك', p: [`تقدر تطلب نسخة من بياناتك أو مسح حسابك بالكامل في أي وقت عن طريق مراسلتنا على ${CONTACT}.`] },
      { h: 'الأطفال', p: ['الحساب بيعمله ولي الأمر بس، وبيأكد إنه ولي أمر الطفل قبل إضافته. الطفل يقدر يفتح التطبيق في أي وقت ويشوف القواعد المطبّقة عليه.'] },
    ],
  },
  en: {
    title: 'Privacy Policy',
    intro: "FamilyGuard is a parental-control service. A parent sets rules for their child's phone, and the app applies them openly. This policy explains what data we collect, why, and how we protect it.",
    sections: [
      { h: 'Parent data', p: ['Name, email address and password (stored only as a one-way hash), or your Google account identity if you sign in with Google (name, email and account ID only).', 'Your display language and settings.'] },
      { h: "Child and device data", p: ["The child's name and (optional) birth year entered by the parent.", "From the child's phone: installed apps and their icons, daily time per app, mobile/Wi-Fi data usage, battery level, the status of FamilyGuard's permissions, and the names (domains only) of blocked websites.", "FamilyGuard does not read messages, photos, calls or what the child types, does not record page content, and does not track location.", 'Website filtering happens on the phone itself through DNS; browsing traffic does not pass through our servers.', 'If you open the Router section in the app: the router make, model and firmware version, its home-network address (such as 192.168.1.1) the shape of its login page and, after you sign in to the router, the names of its settings pages and their fields only (field names and types, never anything typed in them), so we know which routers to support. The router user name and password stay encrypted on your phone and are never sent to us, and we do not collect the devices connected to your router or the Wi-Fi name.', "To give each phone one free trial: a one-way scrambled code (hash) made from the phone's Android ID. It cannot be turned back into the ID and is used for nothing else.", 'Internet speed and ping tests (Router section): only test data is exchanged with public test servers (Cloudflare, OVH, Hetzner, Google DNS) the Facebook, YouTube and Messenger sites, and an Amazon Middle East server (to estimate PUBG ping); nothing about you is sent.'] },
      { h: 'How we use it', p: ['Only to apply the rules the parent sets and to show the parent reports and alerts. We do not sell data, use it for advertising, or share it with third parties other than the hosting providers that run the service.'] },
      { h: 'Security and retention', p: ["Data is stored on our own server and all connections are encrypted (HTTPS). Each family can see only its own data.", 'We keep data while the account exists. When a parent removes a child in the dashboard, that child\'s data is deleted.'] },
      { h: 'Your rights', p: [`You can ask for a copy of your data or for full deletion of your account at any time by writing to ${CONTACT}.`] },
      { h: 'Children', p: ["Only a parent can create an account, and they confirm they are the child's parent or guardian before adding a child. The child can open the app at any time to see the rules applied to them."] },
    ],
  },
};

const terms: Record<'ar' | 'en', Doc> = {
  ar: {
    title: 'شروط الاستخدام',
    intro: 'باستخدامك لـ FamilyGuard إنت موافق على الشروط دي.',
    sections: [
      { h: 'مين يستخدمه', p: ['FamilyGuard معمول لأولياء الأمور عشان يحموا أجهزة أولادهم القُصّر. ممنوع استخدامه لمراقبة شخص بالغ أو أي حد من غير علمه.'] },
      { h: 'الشفافية', p: ['التطبيق ظاهر على موبايل الطفل وبيوضّح القواعد المطبّقة. ممنوع محاولة إخفائه أو استخدامه بشكل سري.'] },
      { h: 'حسابك', p: ['إنت مسؤول عن الحفاظ على بيانات دخولك. بلّغنا فورًا لو شكّيت إن حد دخل على حسابك.'] },
      { h: 'حدود الخدمة', p: ['بنبذل أقصى جهدنا عشان الخدمة تشتغل باستمرار، لكن مفيش نظام رقابة كامل 100٪، والخدمة لا تغني عن متابعة ولي الأمر وحواره مع أولاده.'] },
      { h: 'التغييرات', p: [`ممكن نحدّث الشروط دي، وهنوضّح تاريخ آخر تحديث هنا. للتواصل: ${CONTACT}.`] },
    ],
  },
  en: {
    title: 'Terms of Service',
    intro: 'By using FamilyGuard you agree to these terms.',
    sections: [
      { h: 'Who may use it', p: ["FamilyGuard is for parents and legal guardians protecting their minor children's devices. It must not be used to monitor an adult or anyone without their knowledge."] },
      { h: 'Transparency', p: ["The app is visible on the child's phone and shows the rules in place. Do not try to hide it or use it covertly."] },
      { h: 'Your account', p: ['Keep your sign-in details safe, and tell us at once if you think someone else has accessed your account.'] },
      { h: 'Limits', p: ["We work to keep the service running, but no parental-control system is perfect, and it does not replace a parent's own care and conversation with their children."] },
      { h: 'Changes', p: [`We may update these terms; the date of the last update is shown here. Contact: ${CONTACT}.`] },
    ],
  },
};

/** Public privacy policy and terms (linked from Google's consent screen and the stores). */
export default function LegalPage({ kind }: { kind: 'privacy' | 'terms' }) {
  const { i18n, t } = useTranslation();
  const lang = i18n.language === 'en' ? 'en' : 'ar';
  const doc = (kind === 'privacy' ? privacy : terms)[lang];
  return (
    <div className="auth-page">
      <article className="card legal">
        <h1>{doc.title}</h1>
        <p className="muted small">
          FamilyGuard · {lang === 'ar' ? 'آخر تحديث' : 'Last updated'}: {UPDATED}
        </p>
        <p>{doc.intro}</p>
        {doc.sections.map((s) => (
          <section key={s.h}>
            <h2>{s.h}</h2>
            {s.p.map((p) => (
              <p key={p}>{p}</p>
            ))}
          </section>
        ))}
        <p className="center">
          <Link to="/">{t('common.back')}</Link>
        </p>
        <LanguageSwitch />
      </article>
    </div>
  );
}
