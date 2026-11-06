package test;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.dogo.generator.JDOCGenerator;
import com.jdogo.response.JDOCParser;

import model.Customer;
import model.Location;
import model.Product;
import model.Stock;

public class LegacyDocTest {

    @Test
    @SuppressWarnings("unchecked")
    public void testLegacyObjectAndListGenerationAndParsing() throws Exception {
        Location location = new Location();
        location.setId(10);
        location.setOpened(true);
        location.setLocationName("Nasr City");

        Stock stock = new Stock();
        stock.setId(10);
        stock.setLabel("Stock 1");
        stock.setLocation(location);

        Product product = new Product();
        product.setId(1);
        product.setName("Car");
        product.setQuantity(10);
        product.setStock(stock);

        Customer customer1 = new Customer();
        customer1.setId(1);
        customer1.setName("Khaled");
        customer1.setProduct(product);
        customer1.setActivated(true);

        Customer customer2 = new Customer();
        customer2.setId(2);
        customer2.setName("Mahmoud");
        customer2.setProduct(product);
        customer2.setActivated(true);

        List<Customer> customers = new ArrayList<>();
        customers.add(customer1);
        customers.add(customer2);

        JDOCGenerator generator = new JDOCGenerator(Customer.class);
        String singleDoc = generator.generateObject(customer1);
        assertNotNull(singleDoc);
        assertTrue(singleDoc.contains("Khaled"));
        assertTrue(singleDoc.contains("Nasr City"));

        String listDoc = generator.generateObjectList(customers);
        assertNotNull(listDoc);
        assertTrue(listDoc.contains("Khaled"));
        assertTrue(listDoc.contains("Mahmoud"));

        JDOCParser parser = new JDOCParser();
        List<Customer> parsedList = (List<Customer>) parser.getObjectList(Customer.class, listDoc);
        assertNotNull(parsedList);
        assertEquals(2, parsedList.size());
        assertEquals("Khaled", parsedList.get(0).getName());
        assertEquals("Mahmoud", parsedList.get(1).getName());
        assertEquals(Integer.valueOf(1), parsedList.get(0).getId());
        assertEquals(Integer.valueOf(2), parsedList.get(1).getId());
        assertEquals("Car", parsedList.get(0).getProduct().getName());
        assertEquals("Stock 1", parsedList.get(0).getProduct().getStock().getLabel());
        assertEquals("Nasr City", parsedList.get(0).getProduct().getStock().getLocation().getLocationName());
        assertTrue(parsedList.get(0).getProduct().getStock().getLocation().isOpened());
    }
}
