package com.stockbook.app.data

/** One item of a ready list (S2): what a shop of that kind usually sells, with its unit, HSN code and GST rate. */
data class ReadyItem(val group: String, val name: String, val unit: String, val hsn: String, val gst: Double)

/**
 * Ready item lists by kind of shop (S2 in the road-to-10 plan): the owner ticks what they sell and adds prices.
 *
 * Rates are those of GST 2.0, from Notifications 9/2025 and 10/2025-Central Tax (Rate) (in force from 22 September
 * 2025) and 19/2025 (drinks and tobacco from 1 February 2026). Loose grains, flour, dal, curd and jaggery carry no
 * GST; the same goods pre-packed and labelled for retail sale (up to 25 kg) carry 5%. An item whose rate depends on
 * details a list can't know (fruit drinks, soda, diapers, mosquito coils, bulbs) is left out rather than guessed.
 * Tobacco and pan masala are left out too.
 */
object ReadyItems {
    /** The date the rates below were checked against; shown to the owner with the list. */
    const val RATES_AS_OF = "1 February 2026"

    /**
     * The ready list for a kind of shop (as chosen in setup); empty when there is none for that kind yet. Kirana
     * goods suit a grocery shop, a distributor of them, and a shop that chose "Other" or no kind.
     */
    fun forKind(kind: String): List<ReadyItem> = if (kind in KIRANA_KINDS) kirana else emptyList()

    private val KIRANA_KINDS = setOf("grocery", "distributor", "other", "")

    val kirana: List<ReadyItem> by lazy { parse(KIRANA) }

    /** One item per line: group|name|unit|HSN|GST %. */
    internal fun parse(text: String): List<ReadyItem> = text.trim().lines().map { line ->
        val cell = line.trim().split('|')
        ReadyItem(group = cell[0], name = cell[1], unit = cell[2], hsn = cell[3], gst = cell[4].toDouble())
    }
}

private const val KIRANA = """
Rice and grains|Basmati Rice (loose)|KG|1006|0
Rice and grains|Sona Masoori Rice (loose)|KG|1006|0
Rice and grains|Kolam Rice (loose)|KG|1006|0
Rice and grains|Ponni Rice (loose)|KG|1006|0
Rice and grains|Idli Rice (loose)|KG|1006|0
Rice and grains|Brown Rice (loose)|KG|1006|0
Rice and grains|Wheat (loose)|KG|1001|0
Rice and grains|Basmati Rice 1 kg Pack|PCS|1006|5
Rice and grains|Basmati Rice 5 kg Pack|PCS|1006|5
Rice and grains|Rice 5 kg Pack|PCS|1006|5
Rice and grains|Rice 10 kg Bag|BAG|1006|5
Rice and grains|Rice 25 kg Bag|BAG|1006|5
Rice and grains|Poha 500 g Pack|PCS|1904|5
Rice and grains|Poha 1 kg Pack|PCS|1904|5
Flour and sooji|Wheat Atta (loose)|KG|1101|0
Flour and sooji|Maida (loose)|KG|1101|0
Flour and sooji|Sooji / Rava (loose)|KG|1103|0
Flour and sooji|Dalia (loose)|KG|1103|0
Flour and sooji|Besan (loose)|KG|1106|0
Flour and sooji|Wheat Atta 1 kg Pack|PCS|1101|5
Flour and sooji|Wheat Atta 5 kg Pack|PCS|1101|5
Flour and sooji|Wheat Atta 10 kg Bag|BAG|1101|5
Flour and sooji|Maida 500 g Pack|PCS|1101|5
Flour and sooji|Maida 1 kg Pack|PCS|1101|5
Flour and sooji|Sooji 500 g Pack|PCS|1103|5
Flour and sooji|Sooji 1 kg Pack|PCS|1103|5
Flour and sooji|Dalia 500 g Pack|PCS|1103|5
Flour and sooji|Besan 500 g Pack|PCS|1106|5
Flour and sooji|Besan 1 kg Pack|PCS|1106|5
Dal and pulses|Toor Dal (loose)|KG|0713|0
Dal and pulses|Moong Dal (loose)|KG|0713|0
Dal and pulses|Moong Whole (loose)|KG|0713|0
Dal and pulses|Masoor Dal (loose)|KG|0713|0
Dal and pulses|Masoor Whole (loose)|KG|0713|0
Dal and pulses|Chana Dal (loose)|KG|0713|0
Dal and pulses|Kabuli Chana (loose)|KG|0713|0
Dal and pulses|Kala Chana (loose)|KG|0713|0
Dal and pulses|Urad Dal (loose)|KG|0713|0
Dal and pulses|Urad Whole (loose)|KG|0713|0
Dal and pulses|Rajma (loose)|KG|0713|0
Dal and pulses|Lobia (loose)|KG|0713|0
Dal and pulses|Dry Green Peas (loose)|KG|0713|0
Dal and pulses|Moth (loose)|KG|0713|0
Dal and pulses|Toor Dal 500 g Pack|PCS|0713|5
Dal and pulses|Toor Dal 1 kg Pack|PCS|0713|5
Dal and pulses|Moong Dal 500 g Pack|PCS|0713|5
Dal and pulses|Moong Dal 1 kg Pack|PCS|0713|5
Dal and pulses|Masoor Dal 1 kg Pack|PCS|0713|5
Dal and pulses|Chana Dal 1 kg Pack|PCS|0713|5
Dal and pulses|Urad Dal 1 kg Pack|PCS|0713|5
Dal and pulses|Kabuli Chana 1 kg Pack|PCS|0713|5
Dal and pulses|Rajma 1 kg Pack|PCS|0713|5
Sugar, salt and jaggery|Sugar (loose)|KG|1701|5
Sugar, salt and jaggery|Sugar 1 kg Pack|PCS|1701|5
Sugar, salt and jaggery|Sugar 5 kg Pack|PCS|1701|5
Sugar, salt and jaggery|Mishri|KG|1701|5
Sugar, salt and jaggery|Jaggery / Gur (loose)|KG|1701|0
Sugar, salt and jaggery|Jaggery 1 kg Pack|PCS|1701|5
Sugar, salt and jaggery|Salt 1 kg Pack|PCS|2501|0
Sugar, salt and jaggery|Rock Salt / Sendha Namak|KG|2501|0
Sugar, salt and jaggery|Black Salt / Kala Namak|KG|2501|0
Edible oil and ghee|Mustard Oil 1 L|PCS|1514|5
Edible oil and ghee|Mustard Oil 5 L Can|PCS|1514|5
Edible oil and ghee|Mustard Oil (loose)|LTR|1514|5
Edible oil and ghee|Sunflower Oil 1 L|PCS|1512|5
Edible oil and ghee|Sunflower Oil 5 L Can|PCS|1512|5
Edible oil and ghee|Groundnut Oil 1 L|PCS|1508|5
Edible oil and ghee|Groundnut Oil 5 L Can|PCS|1508|5
Edible oil and ghee|Soyabean Oil 1 L|PCS|1507|5
Edible oil and ghee|Soyabean Oil 5 L Can|PCS|1507|5
Edible oil and ghee|Palm Oil 1 L|PCS|1511|5
Edible oil and ghee|Palm Oil 15 kg Tin|PCS|1511|5
Edible oil and ghee|Ghee 200 ml|PCS|0405|5
Edible oil and ghee|Ghee 500 ml|PCS|0405|5
Edible oil and ghee|Ghee 1 L|PCS|0405|5
Edible oil and ghee|Butter 100 g|PCS|0405|5
Edible oil and ghee|Butter 500 g|PCS|0405|5
Milk and dairy|Milk 500 ml Packet|PCS|0401|0
Milk and dairy|Milk 1 L Packet|PCS|0401|0
Milk and dairy|Milk (loose)|LTR|0401|0
Milk and dairy|UHT Milk 1 L|PCS|0401|0
Milk and dairy|Curd (loose)|KG|0403|0
Milk and dairy|Curd 400 g Cup|PCS|0403|5
Milk and dairy|Curd 1 kg Pack|PCS|0403|5
Milk and dairy|Paneer 200 g|PCS|0406|0
Milk and dairy|Paneer (loose)|KG|0406|0
Milk and dairy|Cheese Slices 200 g|PCS|0406|5
Milk and dairy|Cheese Cubes 200 g|PCS|0406|5
Milk and dairy|Condensed Milk 400 g|PCS|0402|5
Milk and dairy|Eggs|PCS|0407|0
Milk and dairy|Eggs Tray (30)|PCS|0407|0
Tea and coffee|Tea 100 g|PCS|0902|5
Tea and coffee|Tea 250 g|PCS|0902|5
Tea and coffee|Tea 500 g|PCS|0902|5
Tea and coffee|Tea 1 kg|PCS|0902|5
Tea and coffee|Tea (loose)|KG|0902|5
Tea and coffee|Green Tea 25 Bags|PCS|0902|5
Tea and coffee|Tea Bags 25|PCS|0902|5
Tea and coffee|Filter Coffee Powder 200 g|PCS|0901|5
Tea and coffee|Filter Coffee Powder 500 g|PCS|0901|5
Tea and coffee|Instant Coffee 50 g|PCS|2101|5
Tea and coffee|Instant Coffee 100 g|PCS|2101|5
Tea and coffee|Instant Coffee Sachet|PCS|2101|5
Spices and masala|Jeera / Cumin (loose)|KG|0909|5
Spices and masala|Jeera 100 g Pack|PCS|0909|5
Spices and masala|Saunf / Fennel (loose)|KG|0909|5
Spices and masala|Dhaniya Whole / Coriander Seeds|KG|0909|5
Spices and masala|Ajwain|KG|0909|5
Spices and masala|Black Pepper (loose)|KG|0904|5
Spices and masala|Black Pepper 50 g Pack|PCS|0904|5
Spices and masala|Dry Red Chilli Whole|KG|0904|5
Spices and masala|Red Chilli Powder 100 g|PCS|0904|5
Spices and masala|Red Chilli Powder 200 g|PCS|0904|5
Spices and masala|Red Chilli Powder (loose)|KG|0904|5
Spices and masala|Kashmiri Chilli Powder 100 g|PCS|0904|5
Spices and masala|Elaichi / Green Cardamom|KG|0908|5
Spices and masala|Elaichi 20 g Pack|PCS|0908|5
Spices and masala|Jaiphal / Nutmeg|KG|0908|5
Spices and masala|Laung / Cloves|KG|0907|5
Spices and masala|Laung 50 g Pack|PCS|0907|5
Spices and masala|Haldi / Turmeric Powder 100 g|PCS|0910|5
Spices and masala|Haldi Powder 200 g|PCS|0910|5
Spices and masala|Haldi Powder (loose)|KG|0910|5
Spices and masala|Dhaniya Powder 100 g|PCS|0910|5
Spices and masala|Dhaniya Powder 200 g|PCS|0910|5
Spices and masala|Methi Seeds|KG|0910|5
Spices and masala|Garam Masala 100 g|PCS|0910|5
Spices and masala|Chicken Masala 100 g|PCS|0910|5
Spices and masala|Meat Masala 100 g|PCS|0910|5
Spices and masala|Chole Masala 100 g|PCS|0910|5
Spices and masala|Sambar Masala 100 g|PCS|0910|5
Spices and masala|Pav Bhaji Masala 100 g|PCS|0910|5
Spices and masala|Kitchen King Masala 100 g|PCS|0910|5
Spices and masala|Chaat Masala 100 g|PCS|0910|5
Spices and masala|Biryani Masala 50 g|PCS|0910|5
Dry fruits|Almonds / Badam (loose)|KG|0802|5
Dry fruits|Almonds 100 g Pack|PCS|0802|5
Dry fruits|Almonds 250 g Pack|PCS|0802|5
Dry fruits|Cashew / Kaju (loose)|KG|0801|5
Dry fruits|Cashew 100 g Pack|PCS|0801|5
Dry fruits|Cashew 250 g Pack|PCS|0801|5
Dry fruits|Raisins / Kishmish (loose)|KG|0806|5
Dry fruits|Raisins 100 g Pack|PCS|0806|5
Dry fruits|Walnuts / Akhrot|KG|0802|5
Dry fruits|Pistachio / Pista|KG|0802|5
Dry fruits|Roasted Salted Cashew 100 g|PCS|2008|5
Biscuits and snacks|Glucose Biscuits Small Pack|PCS|1905|5
Biscuits and snacks|Glucose Biscuits Family Pack|PCS|1905|5
Biscuits and snacks|Cream Biscuits|PCS|1905|5
Biscuits and snacks|Marie Biscuits|PCS|1905|5
Biscuits and snacks|Salted Crackers|PCS|1905|5
Biscuits and snacks|Cookies|PCS|1905|5
Biscuits and snacks|Digestive Biscuits|PCS|1905|5
Biscuits and snacks|Rusk|PCS|1905|5
Biscuits and snacks|Khari|PCS|1905|5
Biscuits and snacks|Cake Slice|PCS|1905|5
Biscuits and snacks|Cup Cake|PCS|1905|5
Biscuits and snacks|Aloo Bhujia 200 g|PCS|2106|5
Biscuits and snacks|Aloo Bhujia 400 g|PCS|2106|5
Biscuits and snacks|Namkeen Mixture 200 g|PCS|2106|5
Biscuits and snacks|Namkeen Mixture 400 g|PCS|2106|5
Biscuits and snacks|Moong Dal Namkeen 200 g|PCS|2106|5
Biscuits and snacks|Sev 200 g|PCS|2106|5
Biscuits and snacks|Namkeen (loose)|KG|2106|5
Biscuits and snacks|Small Namkeen Packet|PCS|2106|5
Sweets and chocolates|Chocolate Bar|PCS|1806|5
Sweets and chocolates|Chocolate Small|PCS|1806|5
Sweets and chocolates|Chocolate Box|PCS|1806|5
Sweets and chocolates|Toffee / Candy|PCS|1704|5
Sweets and chocolates|Toffee Jar|PCS|1704|5
Sweets and chocolates|Chewing Gum|PCS|1704|5
Sweets and chocolates|Lollipop|PCS|1704|5
Sweets and chocolates|Mithai / Sweets (loose)|KG|2106|5
Sweets and chocolates|Soan Papdi 250 g|PCS|2106|5
Sweets and chocolates|Gulab Jamun Tin 1 kg|PCS|2106|5
Sweets and chocolates|Rasgulla Tin 1 kg|PCS|2106|5
Ready to cook|Instant Noodles Single|PCS|1902|5
Ready to cook|Instant Noodles 4 Pack|PCS|1902|5
Ready to cook|Pasta 500 g|PCS|1902|5
Ready to cook|Macaroni 500 g|PCS|1902|5
Ready to cook|Vermicelli / Seviyan 200 g|PCS|1902|5
Ready to cook|Vermicelli 500 g|PCS|1902|5
Ready to cook|Cornflakes 250 g|PCS|1904|5
Ready to cook|Cornflakes 500 g|PCS|1904|5
Ready to cook|Tomato Ketchup 200 g|PCS|2103|5
Ready to cook|Tomato Ketchup 1 kg|PCS|2103|5
Ready to cook|Chilli Sauce 200 g|PCS|2103|5
Ready to cook|Soya Sauce 200 ml|PCS|2103|5
Ready to cook|Mayonnaise 250 g|PCS|2103|5
Ready to cook|Mixed Fruit Jam 200 g|PCS|2007|5
Ready to cook|Mixed Fruit Jam 500 g|PCS|2007|5
Ready to cook|Honey 250 g|PCS|0409|5
Ready to cook|Honey 500 g|PCS|0409|5
Bread and bakery|Bread (white)|PCS|1905|0
Bread and bakery|Brown Bread|PCS|1905|0
Bread and bakery|Pav|PCS|1905|0
Bread and bakery|Papad 200 g|PCS|1905|0
Bread and bakery|Papad (loose)|KG|1905|0
Drinks and water|Drinking Water 500 ml|PCS|2201|5
Drinks and water|Drinking Water 1 L|PCS|2201|5
Drinks and water|Drinking Water 2 L|PCS|2201|5
Drinks and water|Drinking Water 20 L Jar|PCS|2201|5
Drinks and water|Fruit Juice 200 ml|PCS|2009|5
Drinks and water|Fruit Juice 1 L|PCS|2009|5
Drinks and water|Cold Drink 250 ml|PCS|2202|40
Drinks and water|Cold Drink 600 ml|PCS|2202|40
Drinks and water|Cold Drink 1.25 L|PCS|2202|40
Drinks and water|Cold Drink 2 L|PCS|2202|40
Drinks and water|Energy Drink 250 ml|PCS|2202|40
Bath and body|Bath Soap|PCS|3401|5
Bath and body|Bath Soap 4 Pack|PCS|3401|5
Bath and body|Shampoo Sachet|PCS|3305|5
Bath and body|Shampoo 180 ml|PCS|3305|5
Bath and body|Shampoo 340 ml|PCS|3305|5
Bath and body|Coconut Oil 100 ml|PCS|1513|5
Bath and body|Coconut Oil 250 ml|PCS|1513|5
Bath and body|Hair Oil 200 ml|PCS|3305|5
Bath and body|Toothpaste 100 g|PCS|3306|5
Bath and body|Toothpaste 200 g|PCS|3306|5
Bath and body|Toothbrush|PCS|9603|5
Bath and body|Talcum Powder 100 g|PCS|3304|5
Bath and body|Talcum Powder 300 g|PCS|3304|5
Bath and body|Shaving Cream|PCS|3307|5
Bath and body|Sanitary Pads|PCS|9619|0
Cleaning and household|Detergent Powder 500 g|PCS|3402|18
Cleaning and household|Detergent Powder 1 kg|PCS|3402|18
Cleaning and household|Detergent Powder (loose)|KG|3402|18
Cleaning and household|Liquid Detergent 1 L|PCS|3402|18
Cleaning and household|Dishwash Liquid 500 ml|PCS|3402|18
Cleaning and household|Toilet Cleaner 500 ml|PCS|3402|18
Cleaning and household|Phenyl 1 L|PCS|3808|18
Cleaning and household|Floor Cleaner 1 L|PCS|3808|18
Cleaning and household|Agarbatti|PCS|3307|5
Cleaning and household|Matchbox|PCS|3605|5
Cleaning and household|Matchbox Pack (10)|PCS|3605|5
Cleaning and household|Candles|PCS|3406|5
Cleaning and household|Aluminium Foil|PCS|7607|18
Cleaning and household|Tissue Paper|PCS|4818|18
Cleaning and household|Battery AA|PCS|8506|18
Cleaning and household|Battery AAA|PCS|8506|18
Stationery|Notebook|PCS|4820|0
Stationery|Long Notebook|PCS|4820|0
"""
