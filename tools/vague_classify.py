import json, re
extra = json.load(open('/tmp/extra.json', encoding='utf-8'))
base = json.load(open('/tmp/base.json', encoding='utf-8'))
hifz = json.load(open('/tmp/hifz.json', encoding='utf-8'))

# v1.5.11: القائمتان موحَّدتان — كل عنوان كتاب يظهر في مصادر بنك الأسئلة
# (questions.js) موجود هنا، فلا يُصنَّف مصدر كتابٍ مسمّى «غامضاً» بعد اليوم.
NAMED_BOOKS = [ 'صحيح البخاري','صحيح مسلم','سنن الترمذي','سنن أبي داود',
 'سنن النسائي','سنن ابن ماجه','موطأ مالك','سيرة ابن هشام',
 'الرحيق المختوم','البداية والنهاية','تاريخ الطبري','الكامل في التاريخ',
 'نفح الطيب','مقدمة ابن الصلاح','نخبة الفكر','كتاب التوحيد',
 'زاد المعاد','الطبقات الكبرى','الإصابة في تمييز الصحابة','الاستيعاب',
 'السلوك لمعرفة دول الملوك','تاريخ الدولة العثمانية','المصحف الشريف','شعب الإيمان',
 'مسند أحمد','صحيح ابن حبان','سنن الدارمي','المعجم',
 'تفسير ابن كثير','تفسير الطبري','فتح الباري','شرح النووي',
 'رياض الصالحين','الأذكار','بلوغ المرام','عمدة الأحكام',
 'صحيح الجامع','السلسلة الصحيحة','ضعيف','الضعيفة',
 'إسلام ويب','فتاوى','الدرر السنية','الموسوعة',
 'المغني لابن قدامة','الفقه المنهجي','صفة صلاة النبي','الأربعون النووية',
 'تاريخ الحكماء','الجبر والمقابلة','سير أعلام النبلاء','العقيدة الطحاوية',
 'شرح العقيدة الطحاوية','لوامع الأنوار البهية','القرآن الكريم','التفسير والبيان لأحكام القرآن',
 'تاريخ الخلفاء','عيون الأنباء في طبقات الأطباء','البيان المغرب','الخطط للمقريزي',
 'فتوح البلدان','الطبراني في الكبير','المعجم الكبير','المعجم الأوسط',
 'صحيح ابن خزيمة','سنن البيهقي','الإتقان في علوم القرآن','العقيدة الواسطية',
 'بداية المجتهد ونهاية المقتصد','تاريخ الدولة العلية العثمانية','شذرات الذهب','وفيات الأعيان',
 'صحيح الترغيب والترهيب']

def has_specific(s):
    if re.search(r'حديث\s*\d+', s): return 'hadith-number'
    if re.search(r'الآية\s*\d+|الآيات\s*\d+|الآيتان\s*\d+', s): return 'ayah-number'
    if re.search(r'\(\d+-\d+هـ\)', s): return 'person-with-dates'
    if re.search(r'رقم\s*\d+', s): return 'number'
    if re.search(r'،\s*\d+\s*آية|،\s*\d+\s*آيات', s): return 'verse-count'
    for b in NAMED_BOOKS:
        if b in s: return 'named-book:'+b
    return None

def classify(s):
    """returns (class, reason) class in vague|semi|specific"""
    s = (s or '').strip()
    generic_prefix = s.startswith('كتب ') or s.startswith('التاريخ الإسلامي') or s.startswith('علوم القرآن')
    spec = has_specific(s)
    if generic_prefix:
        if spec: return ('semi', spec)
        return ('vague', 'generic-prefix-no-specific-element')
    if spec: return ('specific', spec)
    # bare surah name = specific chapter (borderline, flagged separately)
    if re.match(r'^سورة\s+\S+$', s) or re.match(r'^سورة\s+\S+،\s*\d+\s*آيات?$', s):
        return ('specific', 'bare-surah-name-borderline')
    if s.startswith('سورة '):
        return ('specific', 'surah-ref')
    return ('vague', 'no-specific-element')

from collections import Counter, defaultdict
for name, arr in [('EXTRA', extra), ('BASE', base), ('HIFZ', hifz)]:
    cnt = Counter()
    by_cls = defaultdict(list)
    for x in arr:
        c, r = classify(x.get('source'))
        cnt[c]+=1; by_cls[c].append((x['id'], x.get('source'), r))
    print(f"== {name}: {dict(cnt)}")
    for c in ('vague','semi'):
        print(f"  -- {c} ({len(by_cls[c])}):")
        for i,s,r in sorted(by_cls[c]):
            print(f"     {i}: {s}  [{r}]")
    json.dump({c: sorted(by_cls[c]) for c in by_cls}, open(f'/tmp/vague_{name.lower()}.json','w',encoding='utf-8'), ensure_ascii=False)

# distinct sources classified vague/semi across EXTRA - show source text grouping
print("\n== EXTRA vague grouped by source text:")
grp = defaultdict(list)
for x in extra:
    c,r = classify(x.get('source'))
    if c=='vague': grp[x.get('source')].append(x['id'])
for s, ids in sorted(grp.items(), key=lambda kv: -len(kv[1])):
    print(f"  {len(ids):3d} | {s} | {sorted(ids)}")
print("\n== EXTRA semi grouped by source text:")
grp2 = defaultdict(list)
for x in extra:
    c,r = classify(x.get('source'))
    if c=='semi': grp2[x.get('source')].append(x['id'])
for s, ids in sorted(grp2.items(), key=lambda kv: -len(kv[1])):
    print(f"  {len(ids):3d} | {s} | {sorted(ids)}")
